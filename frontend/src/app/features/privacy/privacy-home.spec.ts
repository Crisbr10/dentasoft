import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { PrivacyHome } from './privacy-home';

const API = 'https://api.dentasoft.test';

describe('PrivacyHome', () => {
  let fixture: ComponentFixture<PrivacyHome>;
  let http: HttpTestingController;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      imports: [PrivacyHome, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        {
          provide: ActiveClinic,
          useValue: { roles: signal(['ADMIN_CLINICA', 'ODONTOLOGO']), id: signal('clinic-1') },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PrivacyHome);
    fixture.detectChanges();
    // Every block reads its own data; invented, and empty where nothing is needed.
    await answer('consent-texts', []);
    await answer('consent-purposes', [{ purpose: 'MARKETING', offered: true }]);
    await answer('settings', {
      defaultAppointmentMinutes: 30,
      retentionYears: 15,
      effectiveRetentionYears: 15,
      minimumRetentionYears: 5,
      version: 1,
    });
    await fixture.whenStable();
    fixture.detectChanges();
  });

  async function answer(path: string, body: object): Promise<void> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match(
        (req) => req.method === 'GET' && req.url === `${API}/api/v1/clinic/${path}`,
      );
      expect(found.length).toBe(1);
    });
    found[0].flush(body);
  }

  afterEach(() => {
    http.verify();
  });

  it('is the h2 of the section, with each block as an h3 section after it, in order', async () => {
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('h1')).toBeNull();
    const headings = [...root.querySelectorAll('h2, h3')].map((h) => [
      h.tagName,
      h.textContent?.trim(),
    ]);
    expect(headings).toEqual([
      ['H2', es.privacy.title],
      ['H3', es.privacy.texts.title],
      ['H3', es.privacy.offered.title],
      ['H3', es.privacy.retention.title],
      ['H3', es.privacy.export.title],
    ]);
    expect(root.querySelectorAll('article h4').length).toBe(3);
    for (const h3 of root.querySelectorAll('h3')) {
      const section = h3.closest('section');
      expect(section?.getAttribute('aria-labelledby')).toBe(h3.id);
    }
  });
});
