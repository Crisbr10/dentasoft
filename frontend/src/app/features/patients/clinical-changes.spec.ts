import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ClinicalChanges } from './clinical-changes';

const API = 'https://api.dentasoft.test';
const URL = `${API}/api/v1/clinic/patients/p-1/clinical/history`;

describe('ClinicalChanges', () => {
  let fixture: ComponentFixture<ClinicalChanges>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ClinicalChanges, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ClinicalChanges);
    fixture.componentRef.setInput('patientId', 'p-1');
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  async function shows(text: string): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      fixture.detectChanges();
      expect(root().textContent).toContain(text);
    });
  }

  function show(): void {
    root().querySelector('button')!.click();
  }

  it('loads the history only when asked, and shows withdrawals with their reason', async () => {
    await fixture.whenStable();
    expect(http.match(() => true)).toEqual([]);

    show();
    http.expectOne(URL).flush({
      allergies: [
        {
          allergyId: 'a1',
          version: 1,
          change: 'WITHDRAWN',
          substance: 'Penicilina',
          severity: 'SEVERE',
          withdrawalReason: 'REFUTED',
          recordedAt: '2026-11-20T09:00:00Z',
        },
      ],
      medicalHistory: [{ version: 0, change: 'CREATED', conditions: 'Asma' }],
    });
    await shows('Penicilina');

    const text = root().textContent ?? '';
    expect(text).toContain(es.patients.clinical.changes.kinds.WITHDRAWN);
    expect(text).toContain(es.patients.clinical.allergies.withdrawal.reasons.REFUTED);
    expect(text).toContain('Asma');
  });

  it('says when there is no history yet', async () => {
    show();
    http.expectOne(URL).flush({ allergies: [], medicalHistory: [] });
    await shows(es.patients.clinical.changes.empty);
  });

  it('loads an open history again when the clinical data changes', async () => {
    show();
    http.expectOne(URL).flush({ allergies: [], medicalHistory: [] });
    await shows(es.patients.clinical.changes.empty);

    fixture.componentRef.setInput('revision', 1);
    fixture.detectChanges();
    await vi.waitFor(() => expect(http.match(URL).length).toBe(1));
  });

  it('offers to retry a failure', async () => {
    show();
    http.expectOne(URL).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.patients.tabState.failed);
  });
});
