import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { PrivacyHome } from './privacy-home';

const API = 'https://api.dentasoft.test';
const SETTINGS_URL = `${API}/api/v1/clinic/settings`;
const ERASURES = `${API}/api/v1/clinic/patient-erasures`;

// An invented patient whose retention period has expired.
const ANA = {
  patientId: '0190a1b2-0000-7000-8000-000000000001',
  recordNumber: 12,
  givenName: 'Ana',
  familyName: 'Prueba Ejemplo',
  active: true,
  lastCareDate: '2010-03-04',
  retentionYears: 15,
  eligibleFrom: '2025-03-04',
};

const SETTINGS = {
  defaultAppointmentMinutes: 30,
  retentionYears: 15,
  effectiveRetentionYears: 15,
  minimumRetentionYears: 5,
  version: 1,
};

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
    // Every block reads its own data; invented, and empty where nothing is needed. The retention
    // period and the blocking period are two blocks over the same settings: each reads them.
    await answer('consent-texts', []);
    await answer('consent-purposes', [{ purpose: 'MARKETING', offered: true }]);
    await answer('settings', SETTINGS, 2);
    await answer('patient-erasures/candidates', [ANA]);
    await answer('patient-erasures/blocked', []);
    await settle();
  });

  async function settle(): Promise<void> {
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  /** Answers the `times` GETs of a path, all at once. */
  async function answer(path: string, body: object, times = 1): Promise<void> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match(
        (req) => req.method === 'GET' && req.url === `${API}/api/v1/clinic/${path}`,
      );
      expect(found.length).toBe(times);
    });
    found.forEach((request) => request.flush(body));
  }

  async function expectRequest(method: string, url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.method === method && req.url === url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  /** The block with that heading. */
  function block(title: string): HTMLElement {
    return [...(fixture.nativeElement as HTMLElement).querySelectorAll('section')].find(
      (section) => section.querySelector('h3')?.textContent?.trim() === title,
    ) as HTMLElement;
  }

  async function type(field: HTMLInputElement, value: string): Promise<void> {
    field.value = value;
    field.dispatchEvent(new Event('input'));
    field.dispatchEvent(new Event('blur'));
    await settle();
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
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
      ['H3', es.privacy.blocking.title],
      ['H3', es.privacy.candidates.title],
      ['H3', es.privacy.blocked.title],
      ['H3', es.privacy.export.title],
    ]);
    expect(root.querySelectorAll('article h4').length).toBe(3);
    for (const h3 of root.querySelectorAll('h3')) {
      const section = h3.closest('section');
      expect(section?.getAttribute('aria-labelledby')).toBe(h3.id);
    }
  });

  it('lets the retention period and the blocking period be saved one after the other', async () => {
    const blocking = block(es.privacy.blocking.title);
    await type(blocking.querySelector('input')!, '24');
    (blocking.querySelector('.form-actions__save') as HTMLButtonElement).click();
    const first = await expectRequest('PUT', SETTINGS_URL);
    expect(first.request.body).toMatchObject({ erasureBlockingMonths: 24, version: 1 });
    first.flush({ ...SETTINGS, erasureBlockingMonths: 24, version: 2 });
    // The list of blocked patients is read again: the period decides who can be destroyed.
    await answer('patient-erasures/blocked', []);
    await vi.waitFor(async () => {
      await settle();
      expect(blocking.textContent).toContain(es.privacy.blocking.saved);
    });

    // The retention block read version 1; it has been told that the settings are now at 2.
    const retention = block(es.privacy.retention.title);
    await type(retention.querySelector('input')!, '20');
    (retention.querySelector('.form-actions__save') as HTMLButtonElement).click();
    const second = await expectRequest('PUT', SETTINGS_URL);
    expect(second.request.body).toMatchObject({ retentionYears: 20, version: 2 });
    expect(second.request.body).not.toHaveProperty('erasureBlockingMonths');
    second.flush({
      ...SETTINGS,
      erasureBlockingMonths: 24,
      retentionYears: 20,
      effectiveRetentionYears: 20,
      version: 3,
    });
    await vi.waitFor(async () => {
      await settle();
      expect(retention.textContent).toContain('Guardado: la clínica conserva los datos 20 años.');
    });

    // And back: the blocking block saves with version 3, not 2.
    await type(blocking.querySelector('input')!, '36');
    (blocking.querySelector('.form-actions__save') as HTMLButtonElement).click();
    const third = await expectRequest('PUT', SETTINGS_URL);
    expect(third.request.body).toMatchObject({ erasureBlockingMonths: 36, version: 3 });
    third.flush({ ...SETTINGS, erasureBlockingMonths: 36, version: 4 });
    await answer('patient-erasures/blocked', []);
  });

  it('goes from the blocked patients to where their missing period is set', async () => {
    const candidates = block(es.privacy.candidates.title);
    (candidates.querySelector('tbody input[type="checkbox"]') as HTMLInputElement).click();
    await settle();
    (candidates.querySelector('[data-block]') as HTMLButtonElement).click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', `${ERASURES}/blocks`)).flush([{ patientId: ANA.patientId }]);
    await answer('patient-erasures/blocked', [
      { erasure: { patientId: ANA.patientId }, held: false, destroyable: false },
    ]);
    await answer('patient-erasures/candidates', []);
    let link: HTMLElement | null = null;
    await vi.waitFor(async () => {
      await settle();
      link = block(es.privacy.blocked.title).querySelector('[data-set-period]');
      expect(link).not.toBeNull();
    });

    const scrolled = vi.fn();
    Element.prototype.scrollIntoView = scrolled;
    link!.click();
    await settle();

    expect(document.activeElement?.textContent?.trim()).toBe(es.privacy.blocking.title);
    expect(scrolled).toHaveBeenCalledOnce();
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
  });

  it('reads the list of blocked patients again after some are blocked', async () => {
    const candidates = block(es.privacy.candidates.title);
    (candidates.querySelector('tbody input[type="checkbox"]') as HTMLInputElement).click();
    await settle();
    (candidates.querySelector('[data-block]') as HTMLButtonElement).click();
    (await dialogButton('.confirm-dialog__confirm')).click();

    (await expectRequest('POST', `${ERASURES}/blocks`)).flush([{ patientId: ANA.patientId }]);
    const blocked = {
      erasure: { patientId: ANA.patientId, blockedAt: '2026-12-18T09:00:00Z' },
      destroyableFrom: '2028-12-18T09:00:00Z',
      held: false,
      destroyable: false,
    };
    await answer('patient-erasures/blocked', [blocked]);
    await answer('patient-erasures/candidates', []);

    await vi.waitFor(async () => {
      await settle();
      expect(block(es.privacy.blocked.title).textContent).toContain('0190a1b2');
      expect(candidates.textContent).toContain(es.privacy.candidates.empty);
    });
  });
});
