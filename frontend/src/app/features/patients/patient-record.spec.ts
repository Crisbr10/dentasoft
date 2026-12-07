import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { WritableSignal, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PatientDetails } from '../../api/models/patient-details';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { PatientRecord } from './patient-record';

const API = 'https://api.dentasoft.test';
const PATIENTS = `${API}/api/v1/clinic/patients`;

// Invented data only.
const ANA: PatientDetails = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  recordNumber: 12,
  givenName: 'Ana',
  familyName: 'Prueba Ejemplo',
  birthDate: '1980-03-04',
  sex: 'FEMALE',
  phone: '+34 600 000 001',
  version: 3,
};
const URL_OF_ANA = `${PATIENTS}/${ANA.id}`;
const CLINICAL_OF_ANA = `${URL_OF_ANA}/clinical`;

describe('PatientRecord', () => {
  let harness: RouterTestingHarness;
  let http: HttpTestingController;
  let roles: WritableSignal<readonly ClinicRole[]>;

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['ODONTOLOGO']);
    TestBed.configureTestingModule({
      imports: [translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'pacientes/:id', component: PatientRecord }]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { roles, id: signal('clinic-1') } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
  });

  function root(): HTMLElement {
    return harness.routeNativeElement as HTMLElement;
  }

  async function settle(): Promise<void> {
    await harness.fixture.whenStable();
    harness.detectChanges();
    await harness.fixture.whenStable();
  }

  async function open(held: readonly ClinicRole[]): Promise<void> {
    roles.set(held);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(`/pacientes/${ANA.id}`);
  }

  async function expectRequest(method: string, url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await harness.fixture.whenStable();
      found = http.match((req) => req.method === method && req.url === url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function shows(text: string): Promise<void> {
    await vi.waitFor(async () => {
      await settle();
      expect(root().textContent).toContain(text);
    });
  }

  function button(text: string): HTMLButtonElement | undefined {
    return [...root().querySelectorAll<HTMLButtonElement>('button')].find(
      (found) => found.textContent?.trim() === text,
    );
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  it('shows a clinician the header, the allergy alert and the details', async () => {
    await open(['ODONTOLOGO']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    (await expectRequest('GET', CLINICAL_OF_ANA)).flush({
      allergyStatus: 'UNKNOWN',
      allergies: [],
    });
    await shows(es.patients.alert.unknown);

    expect(root().querySelector('h1')?.textContent).toContain('Prueba Ejemplo, Ana');
    expect(root().textContent).toContain('Nº de historia 12');
    expect(root().querySelector('.record__details')?.textContent).toContain('+34 600 000 001');
    const tabs = [...root().querySelectorAll('[role="tab"]')];
    expect(tabs[0].textContent).toContain(es.patients.tabs.details);
    expect(tabs[0].getAttribute('aria-selected')).toBe('true');
    expect(tabs[1].textContent).toContain(es.patients.tabs.clinical);
    expect(tabs[1].getAttribute('aria-disabled')).toBe('false');
    expect(tabs[2].textContent).toContain(es.patients.tabs.consents);
    expect(tabs.slice(3).map((tab) => tab.getAttribute('aria-disabled'))).toEqual([
      'true',
      'true',
      'true',
      'true',
    ]);
  });

  it('does not ask for the allergies, nor show the alert, to a non-clinical role', async () => {
    await open(['RECEPCION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    await shows('Prueba Ejemplo, Ana');

    expect(http.match((req) => req.url === CLINICAL_OF_ANA)).toEqual([]);
    expect(root().querySelector('app-allergy-alert')).toBeNull();
    expect(root().textContent).not.toContain(es.patients.tabs.clinical);
  });

  it('explains a patient that is not found, and offers to retry a failure', async () => {
    await open(['RECEPCION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.patients.tabState.failed);

    button(es.patients.tabState.retry)!.click();
    (await expectRequest('GET', URL_OF_ANA)).flush(null, {
      status: 404,
      statusText: 'Not Found',
    });
    await shows(es.patients.tabState.notFound);
    expect(button(es.patients.tabState.retry)).toBeUndefined();
  });

  it('keeps the actions a role cannot use out of sight', async () => {
    await open(['FACTURACION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    await shows('Prueba Ejemplo, Ana');

    expect(button(es.patients.record.edit)).toBeUndefined();
    expect(button(es.patients.deactivation.action)).toBeUndefined();
    expect(button(es.patients.reactivation.action)).toBeUndefined();
  });

  it('deactivates the patient with the reason chosen', async () => {
    await open(['RECEPCION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    await shows('Prueba Ejemplo, Ana');

    button(es.patients.deactivation.action)!.click();
    await dialogButton('.reason-dialog__confirm');
    [...document.querySelectorAll<HTMLInputElement>('input[type="radio"]')]
      .find((radio) => radio.value === 'DUPLICATE')!
      .click();
    (await dialogButton('.reason-dialog__confirm')).click();

    const request = await expectRequest('POST', `${URL_OF_ANA}/deactivation`);
    expect(request.request.body).toEqual({ reason: 'DUPLICATE' });
    request.flush(null, { status: 204, statusText: 'No Content' });
    await shows(es.patients.record.deactivated);

    expect(root().querySelector('[role="status"].record__outcome')?.textContent).toContain(
      es.patients.record.deactivated,
    );
    expect(root().querySelector('.record__status')?.textContent).toContain(
      es.patients.status.DEACTIVATED,
    );
    expect(button(es.patients.record.edit)).toBeUndefined();
    expect(button(es.patients.deactivation.action)).toBeUndefined();
  });

  it('lets an administrator reactivate a deactivated patient', async () => {
    await open(['ADMIN_CLINICA']);
    (await expectRequest('GET', URL_OF_ANA)).flush({
      ...ANA,
      deactivatedAt: '2026-11-01T10:00:00Z',
      deactivationReason: 'DUPLICATE',
    });
    await shows(es.patients.deactivation.reasons.DUPLICATE);

    button(es.patients.reactivation.action)!.click();
    await dialogButton('.reason-dialog__confirm');
    [...document.querySelectorAll<HTMLInputElement>('input[type="radio"]')]
      .find((radio) => radio.value === 'PATIENT_RETURNED')!
      .click();
    (await dialogButton('.reason-dialog__confirm')).click();

    const request = await expectRequest('POST', `${URL_OF_ANA}/reactivation`);
    expect(request.request.body).toEqual({ reason: 'PATIENT_RETURNED' });
    request.flush({ ...ANA, version: 5 });
    await shows(es.patients.record.reactivated);
    expect(root().querySelector('.record__status')).toBeNull();
  });

  it('edits the details in place and shows the saved values', async () => {
    await open(['RECEPCION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    await shows('Prueba Ejemplo, Ana');

    button(es.patients.record.edit)!.click();
    await settle();
    const phone = root().querySelector('[formcontrolname="phone"]') as HTMLInputElement;
    expect(phone.value).toBe('+34 600 000 001');
    phone.value = '600 000 009';
    phone.dispatchEvent(new Event('input'));
    button(es.patients.form.save)!.click();

    (await expectRequest('PUT', URL_OF_ANA)).flush({ ...ANA, phone: '600 000 009', version: 4 });
    await shows(es.patients.record.saved);
    expect(root().querySelector('app-patient-form')).toBeNull();
    expect(root().querySelector('.record__details')?.textContent).toContain('600 000 009');
  });

  it('updates the header alert after a clinician adds a severe allergy', async () => {
    await open(['HIGIENISTA']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    (await expectRequest('GET', CLINICAL_OF_ANA)).flush({
      allergyStatus: 'UNKNOWN',
      allergies: [],
    });
    await shows(es.patients.alert.unknown);

    const clinicalTab = [...root().querySelectorAll<HTMLElement>('[role="tab"]')].find((tab) =>
      tab.textContent?.includes(es.patients.tabs.clinical),
    )!;
    clinicalTab.click();
    await shows(es.patients.clinical.allergies.addTitle);

    const substance = root().querySelector(
      '.allergy-add [formcontrolname="substance"]',
    ) as HTMLInputElement;
    substance.value = 'Penicilina';
    substance.dispatchEvent(new Event('input'));
    [...root().querySelectorAll<HTMLButtonElement>('button')]
      .find((found) => found.textContent?.trim() === es.patients.clinical.allergies.add)!
      .click();
    (await expectRequest('POST', `${URL_OF_ANA}/allergies`)).flush({
      id: 'a1',
      substance: 'Penicilina',
      severity: 'UNKNOWN',
      version: 0,
    });
    (await expectRequest('GET', CLINICAL_OF_ANA)).flush({
      allergyStatus: 'ALLERGIES',
      allergies: [{ id: 'a1', substance: 'Penicilina', severity: 'SEVERE', version: 1 }],
    });

    await vi.waitFor(async () => {
      await settle();
      expect(root().querySelector('.allergy-alert__box--error')?.textContent).toContain(
        'Penicilina',
      );
    });
    expect(root().querySelector('app-allergy-alert')?.textContent).not.toContain(
      es.patients.alert.unknown,
    );
  });
});
