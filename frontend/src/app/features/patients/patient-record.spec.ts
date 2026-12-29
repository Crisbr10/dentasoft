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
const PENDING_OF_ANA = `${URL_OF_ANA}/pending-appointments`;
const NOTHING_PENDING = { timeZone: 'Europe/Madrid', upcoming: [], underWay: [], unclosed: [] };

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

  /** Chooses the reason in the dialog on top. */
  function choose(reason: string): void {
    [...document.querySelectorAll<HTMLInputElement>('input[type="radio"]')]
      .filter((radio) => radio.value === reason)
      .at(-1)!
      .click();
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
    expect(tabs[3].textContent).toContain(es.patients.tabs.documents);
    expect(tabs[3].getAttribute('aria-disabled')).toBe('false');
    expect(tabs.slice(4).map((tab) => tab.getAttribute('aria-disabled'))).toEqual([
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
    await shows(es.states.failed);

    button(es.states.retry)!.click();
    (await expectRequest('GET', URL_OF_ANA)).flush(null, {
      status: 404,
      statusText: 'Not Found',
    });
    await shows(es.patients.recordNotFound);
    expect(button(es.states.retry)).toBeUndefined();
  });

  it('keeps the actions a role cannot use out of sight', async () => {
    await open(['FACTURACION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    await shows('Prueba Ejemplo, Ana');

    expect(button(es.patients.record.edit)).toBeUndefined();
    expect(button(es.patients.deactivation.action)).toBeUndefined();
    expect(button(es.patients.reactivation.action)).toBeUndefined();
  });

  describe('legal holds (M04-T08)', () => {
    const HOLDS_OF_ANA = `${URL_OF_ANA}/legal-holds`;

    function legalHoldsTab(): HTMLElement | undefined {
      return [...root().querySelectorAll<HTMLElement>('[role="tab"]')].find((tab) =>
        tab.textContent?.includes(es.patients.tabs.legalHolds),
      );
    }

    it('gives an administrator a tab for them, after the documents, that loads only when opened', async () => {
      await open(['ADMIN_CLINICA']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows('Prueba Ejemplo, Ana');

      const tabs = [...root().querySelectorAll('[role="tab"]')];
      expect(tabs.map((tab) => tab.textContent?.trim()).slice(0, 4)).toEqual([
        es.patients.tabs.details,
        es.patients.tabs.consents,
        es.patients.tabs.documents,
        es.patients.tabs.legalHolds,
      ]);
      expect(legalHoldsTab()?.getAttribute('aria-disabled')).toBe('false');
      // Nothing is asked for until the tab is opened (the afterEach verifies there is no request).
      expect(http.match((req) => req.url === HOLDS_OF_ANA)).toEqual([]);

      legalHoldsTab()!.click();
      (await expectRequest('GET', HOLDS_OF_ANA)).flush([
        { id: 'h1', reason: 'CLAIM', note: 'Reclamación 1', createdAt: '2026-03-04T10:00:00Z' },
      ]);
      await shows(es.patients.legalHolds.place.title);
      expect(root().textContent).toContain('Reclamación 1');
    });

    const OTHERS: [string, ClinicRole[]][] = [
      ['an odontologist', ['ODONTOLOGO']],
      ['a hygienist', ['HIGIENISTA']],
      ['reception', ['RECEPCION']],
      ['billing', ['FACTURACION']],
    ];

    it.each(OTHERS)('hides them from %s', async (_who, held) => {
      await open(held);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      if (held.includes('ODONTOLOGO') || held.includes('HIGIENISTA')) {
        (await expectRequest('GET', CLINICAL_OF_ANA)).flush({
          allergyStatus: 'UNKNOWN',
          allergies: [],
        });
      }
      await shows('Prueba Ejemplo, Ana');

      expect(legalHoldsTab()).toBeUndefined();
      expect(root().textContent).not.toContain(es.patients.tabs.legalHolds);
    });
  });

  it('deactivates the patient with the reason chosen', async () => {
    await open(['RECEPCION']);
    (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
    await shows('Prueba Ejemplo, Ana');
    // Until there is an outcome, its notice draws no box (app-alert collapses when empty).
    expect(root().querySelector('.record__outcome [role="status"]')?.matches(':empty')).toBe(true);

    button(es.patients.deactivation.action)!.click();
    (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);
    await dialogButton('.reason-dialog__confirm');
    expect(document.querySelector('mat-dialog-container app-alert')).toBeNull();
    choose('DUPLICATE');
    (await dialogButton('.reason-dialog__confirm')).click();

    const request = await expectRequest('POST', `${URL_OF_ANA}/deactivation`);
    expect(request.request.body).toEqual({ reason: 'DUPLICATE', appointments: [] });
    request.flush(null, { status: 204, statusText: 'No Content' });
    await shows(es.patients.record.deactivated);

    expect(root().querySelector('.record__outcome [role="status"]')?.textContent).toContain(
      es.patients.record.deactivated,
    );
    expect(root().querySelector('.record__status')?.textContent).toContain(
      es.patients.status.DEACTIVATED,
    );
    expect(button(es.patients.record.edit)).toBeUndefined();
    expect(button(es.patients.deactivation.action)).toBeUndefined();
  });

  describe('the appointments of the deactivation (M04-T10)', () => {
    // 11:30 in Madrid, whatever the browser's time zone.
    const FIRST = {
      id: 'appointment-1',
      version: 2,
      startsAt: '2030-03-04T10:30:00Z',
      endsAt: '2030-03-04T11:00:00Z',
    };
    const SECOND = {
      id: 'appointment-2',
      version: 0,
      startsAt: '2030-07-01T22:30:00Z',
      endsAt: '2030-07-01T23:00:00Z',
    };
    const FIRST_TEXT = 'lunes, 4 de marzo de 2030, 11:30';
    const SECOND_TEXT = 'martes, 2 de julio de 2030, 0:30';

    async function ask(pending: object): Promise<void> {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows('Prueba Ejemplo, Ana');
      button(es.patients.deactivation.action)!.click();
      await answer(pending);
    }

    async function answer(pending: object): Promise<void> {
      (await expectRequest('GET', PENDING_OF_ANA)).flush({ ...NOTHING_PENDING, ...pending });
      await settle();
    }

    /** The dialog on top once it says `text`: a closing one may still be there. */
    async function dialogSays(...texts: string[]): Promise<HTMLElement> {
      let found: HTMLElement | undefined;
      await vi.waitFor(() => {
        found = [...document.querySelectorAll<HTMLElement>('mat-dialog-container')].at(-1);
        for (const text of texts) {
          expect(found?.textContent).toContain(text);
        }
      });
      return found!;
    }

    function refuse(request: TestRequest, code: string): void {
      // The generated client reads the answers of a 204 endpoint as text.
      request.flush(JSON.stringify({ type: `urn:dentasoft:problem:${code}`, status: 409 }), {
        status: 409,
        statusText: 'Conflict',
      });
    }

    it('says how many it cancels and when they are, and sends back the ones it showed', async () => {
      await ask({ upcoming: [FIRST, SECOND] });
      const dialog = await dialogSays('todas sus citas futuras (2)', FIRST_TEXT, SECOND_TEXT);
      expect(dialog.getAttribute('aria-describedby')).toBe('reason-dialog-about');
      choose('DECEASED');
      (await dialogButton('.reason-dialog__confirm')).click();

      const request = await expectRequest('POST', `${URL_OF_ANA}/deactivation`);
      expect(request.request.body).toEqual({
        reason: 'DECEASED',
        appointments: [
          { id: 'appointment-1', version: 2 },
          { id: 'appointment-2', version: 0 },
        ],
      });
      request.flush(null, { status: 204, statusText: 'No Content' });
      await shows(es.patients.record.deactivated);
    });

    it('says which past ones nobody closed, and does not send them', async () => {
      await ask({ unclosed: [FIRST] });
      await dialogSays('citas pasadas sin cerrar (1)', 'plazo de conservación', FIRST_TEXT);
      choose('TRANSFERRED');
      (await dialogButton('.reason-dialog__confirm')).click();

      const request = await expectRequest('POST', `${URL_OF_ANA}/deactivation`);
      expect(request.request.body).toEqual({ reason: 'TRANSFERRED', appointments: [] });
      request.flush(null, { status: 204, statusText: 'No Content' });
      await shows(es.patients.record.deactivated);
    });

    it('does not ask while one is under way: it says when it is, with a link to that day', async () => {
      await ask({ underWay: [SECOND], upcoming: [FIRST] });
      await shows(SECOND_TEXT);

      expect(document.querySelector('mat-dialog-container')).toBeNull();
      const notice = root().querySelector('.record__under-way [role="alert"]')!;
      expect(notice.textContent).toContain(es.patients.deactivation.appointments.underWay);
      expect(notice.querySelector('a')!.getAttribute('href')).toBe('/agenda?dia=2030-07-02');
      expect(button(es.patients.deactivation.action)!.disabled).toBe(false);
    });

    it('warns again, with the reason kept, if they changed meanwhile', async () => {
      await ask({ upcoming: [FIRST] });
      await dialogSays(FIRST_TEXT);
      choose('DECEASED');
      (await dialogButton('.reason-dialog__confirm')).click();
      refuse(
        await expectRequest('POST', `${URL_OF_ANA}/deactivation`),
        'patient-appointments-changed',
      );
      await answer({ upcoming: [{ ...FIRST, version: 3 }, SECOND] });

      await dialogSays(es.patients.deactivation.appointments.changed, FIRST_TEXT, SECOND_TEXT);
      (await dialogButton('.reason-dialog__confirm')).click();
      const request = await expectRequest('POST', `${URL_OF_ANA}/deactivation`);
      expect(request.request.body).toEqual({
        reason: 'DECEASED',
        appointments: [
          { id: 'appointment-1', version: 3 },
          { id: 'appointment-2', version: 0 },
        ],
      });
      request.flush(null, { status: 204, statusText: 'No Content' });
      await shows(es.patients.record.deactivated);
    });

    it('says when it is if the patient arrived meanwhile', async () => {
      await ask({ upcoming: [FIRST] });
      await dialogSays(FIRST_TEXT);
      choose('DECEASED');
      (await dialogButton('.reason-dialog__confirm')).click();
      refuse(
        await expectRequest('POST', `${URL_OF_ANA}/deactivation`),
        'patient-appointment-under-way',
      );
      await answer({ underWay: [FIRST] });

      await shows(FIRST_TEXT);
      expect(root().querySelector('.record__status')).toBeNull();
    });

    // The router reuses the screen when only the patient of the address changes.
    it.each([
      ['its answer', 204],
      ['its failure', 500],
    ])('never shows %s on the record of another patient', async (_, status) => {
      const OTHER = { ...ANA, id: '0190a1b2-0000-7000-8000-000000000002', givenName: 'Eva' };
      await ask({ upcoming: [FIRST] });
      await dialogSays(FIRST_TEXT);
      choose('DECEASED');
      (await dialogButton('.reason-dialog__confirm')).click();
      const request = await expectRequest('POST', `${URL_OF_ANA}/deactivation`);
      await harness.navigateByUrl(`/pacientes/${OTHER.id}`);
      (await expectRequest('GET', `${PATIENTS}/${OTHER.id}`)).flush(OTHER);
      await shows('Prueba Ejemplo, Eva');

      request.flush(null, { status, statusText: 'Late' });
      await settle();
      await settle();

      expect(root().querySelector('h1')?.textContent).toContain('Prueba Ejemplo, Eva');
      expect(root().querySelector('.record__status')).toBeNull();
      expect(root().textContent).not.toContain(es.patients.record.deactivated);
      expect(root().textContent).not.toContain(es.forms.unexpected);
    });

    it('explains that the appointments could not be read, and deactivates nobody', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows('Prueba Ejemplo, Ana');
      button(es.patients.deactivation.action)!.click();
      (await expectRequest('GET', PENDING_OF_ANA)).flush(null, {
        status: 500,
        statusText: 'Error',
      });

      await shows(es.forms.unexpected);
      expect(document.querySelector('mat-dialog-container')).toBeNull();
    });
  });

  it('lets an administrator reactivate a deactivated patient', async () => {
    await open(['ADMIN_CLINICA']);
    (await expectRequest('GET', URL_OF_ANA)).flush({
      ...ANA,
      deactivatedAt: '2026-11-01T10:00:00Z',
      deactivationReason: 'DUPLICATE',
    });
    await shows(es.patients.deactivation.reasons.DUPLICATE);
    (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);

    button(es.patients.reactivation.action)!.click();
    await dialogButton('.reason-dialog__confirm');
    expect(document.querySelector('mat-dialog-container')?.textContent).toContain(
      'Las citas que se anularon al darlo de baja no se recuperan',
    );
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

  it('lets an administrator cancel what a deactivated patient still has to come (M04-T10)', async () => {
    await open(['ADMIN_CLINICA']);
    (await expectRequest('GET', URL_OF_ANA)).flush({
      ...ANA,
      deactivatedAt: '2026-11-01T10:00:00Z',
      deactivationReason: 'DECEASED',
    });
    const appointment = { id: '0190a1b2-0000-7000-8000-0000000000a1', version: 1 };
    (await expectRequest('GET', PENDING_OF_ANA)).flush({
      ...NOTHING_PENDING,
      upcoming: [
        { ...appointment, startsAt: '2030-03-04T10:00:00Z', endsAt: '2030-03-04T10:30:00Z' },
      ],
    });
    await shows('lunes, 4 de marzo de 2030, 11:00');
    // The other way out stays in the header.
    expect(button(es.patients.reactivation.action)).toBeDefined();

    button(es.patients.left.record.cancel)!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    const request = await expectRequest('POST', `${PENDING_OF_ANA}/cancellation`);
    expect(request.request.body).toEqual({ appointments: [appointment] });
    // Nobody reactivates them meanwhile.
    await settle();
    expect(button(es.patients.reactivation.action)!.disabled).toBe(true);
    request.flush(null, { status: 204, statusText: 'No Content' });

    await shows(es.patients.record.appointmentsCancelled);
    expect(button(es.patients.reactivation.action)!.disabled).toBe(false);
    expect(document.activeElement).toBe(root().querySelector('.record__outcome'));
    expect(button(es.patients.left.record.cancel)).toBeUndefined();
  });

  describe('the clinical data of a deactivated patient (#302)', () => {
    const CLINICIAN_ADMIN: ClinicRole[] = ['ADMIN_CLINICA', 'ODONTOLOGO'];
    const DEACTIVATED = {
      ...ANA,
      deactivatedAt: '2026-11-01T10:00:00Z',
      deactivationReason: 'DUPLICATE',
    };
    const PENICILLIN = {
      allergyStatus: 'ALLERGIES',
      allergies: [{ id: 'a1', substance: 'Penicilina', severity: 'SEVERE', version: 1 }],
    };

    const strip = (): HTMLElement => root().querySelector<HTMLElement>('.record__alerts')!;
    const clinicalReads = (): TestRequest[] => http.match((req) => req.url === CLINICAL_OF_ANA);

    async function openDeactivated(): Promise<void> {
      await open(CLINICIAN_ADMIN);
      (await expectRequest('GET', URL_OF_ANA)).flush(DEACTIVATED);
      await shows(es.patients.deactivation.reasons.DUPLICATE);
      (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);
      await settle();
    }

    async function confirmReason(reason: string): Promise<void> {
      await dialogButton('.reason-dialog__confirm');
      choose(reason);
      (await dialogButton('.reason-dialog__confirm')).click();
    }

    function expectUnavailable(): void {
      expect(strip().textContent).toContain(es.patients.clinicalUnavailable);
      expect(strip().querySelector('[role="alert"], .alert--error')).toBeNull();
      expect(root().querySelector('app-allergy-alert')).toBeNull();
      const { failed, none, unknown, loading } = es.patients.alert;
      for (const text of [failed, none, unknown, loading, 'Penicilina']) {
        expect(root().textContent).not.toContain(text);
      }
    }

    it('are not asked for, and the record says they are unavailable instead of an error', async () => {
      await openDeactivated();

      expect(clinicalReads()).toEqual([]);
      expectUnavailable();

      [...root().querySelectorAll<HTMLElement>('[role="tab"]')]
        .find((tab) => tab.textContent?.includes(es.patients.tabs.clinical))!
        .click();
      await vi.waitFor(async () => {
        await settle();
        expect(root().querySelector('.record__clinical')?.textContent).toContain(
          es.patients.clinicalUnavailable,
        );
      });
      expect(root().querySelector('app-allergy-list, app-medical-history-form')).toBeNull();
      expect(clinicalReads()).toEqual([]);
    });

    it('load on reactivating, and until they arrive the strip says it is checking', async () => {
      await openDeactivated();

      button(es.patients.reactivation.action)!.click();
      await confirmReason('PATIENT_RETURNED');
      (await expectRequest('POST', `${URL_OF_ANA}/reactivation`)).flush({ ...ANA, version: 5 });

      const clinical = await expectRequest('GET', CLINICAL_OF_ANA);
      await settle();
      expect(strip().textContent).toContain(es.patients.alert.loading);
      expect(strip().textContent).not.toContain(es.patients.clinicalUnavailable);
      clinical.flush(PENICILLIN);
      await shows('Penicilina');
      expect(strip().querySelector('.alert--error')?.textContent).toContain('Penicilina');
    });

    it('go away as soon as the patient is deactivated, and a late answer does not bring them back', async () => {
      await open(CLINICIAN_ADMIN);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      (await expectRequest('GET', CLINICAL_OF_ANA)).flush(null, {
        status: 500,
        statusText: 'Error',
      });
      await shows(es.patients.alert.failed);
      strip().querySelector<HTMLButtonElement>('app-allergy-alert button')!.click();
      const late = await expectRequest('GET', CLINICAL_OF_ANA);

      button(es.patients.deactivation.action)!.click();
      (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);
      await confirmReason('DUPLICATE');
      (await expectRequest('POST', `${URL_OF_ANA}/deactivation`)).flush(null, {
        status: 204,
        statusText: 'No Content',
      });

      // Before the record is read again, which only brings the reason.
      const again = await expectRequest('GET', URL_OF_ANA);
      await settle();
      expectUnavailable();

      late.flush(PENICILLIN);
      again.flush(DEACTIVATED);
      await shows(es.patients.deactivation.reasons.DUPLICATE);
      (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);
      await settle();
      expectUnavailable();
      expect(clinicalReads()).toEqual([]);
    });

    it('that were on the screen are gone after deactivating', async () => {
      await open(['ODONTOLOGO', 'RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      (await expectRequest('GET', CLINICAL_OF_ANA)).flush(PENICILLIN);
      await shows('Penicilina');

      button(es.patients.deactivation.action)!.click();
      (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);
      await confirmReason('DUPLICATE');
      (await expectRequest('POST', `${URL_OF_ANA}/deactivation`)).flush(null, {
        status: 204,
        statusText: 'No Content',
      });
      await shows(es.patients.record.deactivated);

      expectUnavailable();
    });

    it('are not asked for until the patient is known, nor if the patient cannot be read', async () => {
      await open(['ODONTOLOGO']);
      const patient = await expectRequest('GET', URL_OF_ANA);
      expect(clinicalReads()).toEqual([]);
      patient.flush(null, { status: 500, statusText: 'Error' });
      await shows(es.states.failed);
      expect(clinicalReads()).toEqual([]);

      button(es.states.retry)!.click();
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      const clinical = await expectRequest('GET', CLINICAL_OF_ANA);
      await settle();
      expect(strip().textContent).toContain(es.patients.alert.loading);
      clinical.flush(PENICILLIN);
      await shows('Penicilina');
    });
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
      expect(root().querySelector('app-allergy-alert .alert--error')?.textContent).toContain(
        'Penicilina',
      );
    });
    expect(root().querySelector('app-allergy-alert')?.textContent).not.toContain(
      es.patients.alert.unknown,
    );
  });

  describe('layout (M00-T17)', () => {
    const NAME = 'Prueba Ejemplo, Ana';

    function headings(): (string | undefined)[] {
      return [...root().querySelectorAll('h1')].map((heading) => heading.textContent?.trim());
    }

    it('has one h1 while it loads and once loaded', async () => {
      await open(['RECEPCION']);
      const request = await expectRequest('GET', URL_OF_ANA);
      await settle();
      expect(headings()).toEqual([es.patients.record.title]);

      request.flush(ANA);
      await shows(NAME);
      expect(headings()).toEqual([NAME]);
    });

    it('keeps the one h1 of the page header when the patient is not found', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(null, {
        status: 404,
        statusText: 'Not Found',
      });
      await shows(es.patients.recordNotFound);

      expect(headings()).toEqual([es.patients.record.title]);
      expect(root().querySelector('app-page-header h1')).not.toBeNull();
    });

    it('lays the screen out in a record page, wide, with no width of its own', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows(NAME);

      expect(root().querySelector('app-page')?.getAttribute('data-width')).toBe('wide');
    });

    it('puts the breadcrumbs in «Migas de pan»: the list, then the patient', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows(NAME);

      const nav = root().querySelector(`nav[aria-label="${es.layout.page.breadcrumbs}"]`)!;
      const links = [...nav.querySelectorAll('a')];
      expect(links.map((link) => link.textContent?.trim())).toEqual([es.patients.list.title, NAME]);
      expect(links[0].getAttribute('href')).toBe('/pacientes');
      expect(links[1].getAttribute('href')).toBe(`/pacientes/${ANA.id}`);
      expect(links[1].getAttribute('aria-current')).toBe('page');
      // Going back to the list is the breadcrumb: there is no other link to it.
      expect(root().querySelectorAll('a[href="/pacientes"]')).toHaveLength(1);
    });

    it('also offers the way back to the list while it loads and when it fails', async () => {
      await open(['RECEPCION']);
      const request = await expectRequest('GET', URL_OF_ANA);
      await settle();
      const nav = root().querySelector(`nav[aria-label="${es.layout.page.breadcrumbs}"]`)!;
      expect(nav.querySelector('a[href="/pacientes"]')?.textContent?.trim()).toBe(
        es.patients.list.title,
      );

      request.flush(null, { status: 404, statusText: 'Not Found' });
      await shows(es.patients.recordNotFound);
      expect(nav.querySelector('a[href="/pacientes"]')).not.toBeNull();
    });

    it('shows the key data in one line under the title', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows(NAME);

      const meta = root().querySelector('app-page-header .page-header__meta')!;
      expect(meta.textContent).toContain('Nº de historia 12');
      expect(meta.textContent).toContain('Fecha de nacimiento: 04/03/1980');
      expect(meta.textContent).toContain('Teléfono: +34 600 000 001');
    });

    it('leaves out the key data the patient does not have', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush({
        ...ANA,
        birthDate: undefined,
        phone: undefined,
      });
      await shows(NAME);

      const meta = root().querySelector('app-page-header .page-header__meta')!;
      expect(meta.textContent).toContain('Nº de historia 12');
      expect(meta.textContent).not.toContain('Fecha de nacimiento');
      expect(meta.textContent).not.toContain('Teléfono');
    });

    it('shows no status tag for an active patient', async () => {
      await open(['ADMIN_CLINICA']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows(NAME);

      expect(root().querySelector('.page-header__tags')?.matches(':empty')).toBe(true);
    });

    it('says in words in a tag that the patient is deactivated, and why in the key data', async () => {
      await open(['ADMIN_CLINICA']);
      (await expectRequest('GET', URL_OF_ANA)).flush({
        ...ANA,
        deactivatedAt: '2026-11-01T10:00:00Z',
        deactivationReason: 'DUPLICATE',
      });
      await shows(es.patients.deactivation.reasons.DUPLICATE);
      (await expectRequest('GET', PENDING_OF_ANA)).flush(NOTHING_PENDING);

      expect(root().querySelector('app-page-header .page-header__tags')?.textContent?.trim()).toBe(
        es.patients.status.DEACTIVATED,
      );
      expect(root().querySelector('app-page-header .page-header__meta')?.textContent).toContain(
        es.patients.deactivation.reasons.DUPLICATE,
      );
      const actions = root().querySelector('app-page-header .page-header__actions')!;
      expect(
        [...actions.querySelectorAll('button')].map((found) => found.textContent?.trim()),
      ).toEqual([es.patients.reactivation.action]);
    });

    it('puts the actions in the header, and only those the role may use', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows(NAME);

      const actions = root().querySelector('app-page-header .page-header__actions')!;
      expect(
        [...actions.querySelectorAll('button')].map((found) => found.textContent?.trim()),
      ).toEqual([es.patients.deactivation.action]);
    });

    it('puts the allergy alert in the alert strip, between the header and the tabs', async () => {
      await open(['ODONTOLOGO']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      (await expectRequest('GET', CLINICAL_OF_ANA)).flush({
        allergyStatus: 'UNKNOWN',
        allergies: [],
      });
      await shows(es.patients.alert.unknown);

      const header = root().querySelector('app-page-header')!;
      const strip = root().querySelector('.record__alerts')!;
      const tabs = root().querySelector('mat-tab-group')!;
      expect(strip.querySelector('app-allergy-alert')).not.toBeNull();
      expect(header.compareDocumentPosition(strip) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      expect(strip.compareDocumentPosition(tabs) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      // A warning is announced as a status, like every notice that is not an error.
      expect(strip.querySelector('.alert--warning')?.getAttribute('role')).toBe('status');
    });

    it('announces in the alert strip, as an alert, that the allergies could not be loaded', async () => {
      await open(['ODONTOLOGO']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      (await expectRequest('GET', CLINICAL_OF_ANA)).flush(null, {
        status: 500,
        statusText: 'Error',
      });
      await shows(es.patients.alert.failed);

      const failed = root().querySelector('.record__alerts [role="alert"]')!;
      expect(failed.textContent).toContain(es.patients.alert.failed);

      failed.querySelector('button')!.click();
      (await expectRequest('GET', CLINICAL_OF_ANA)).flush({
        allergyStatus: 'NO_KNOWN_ALLERGIES',
        allergies: [],
      });
      await shows(es.patients.alert.none);
      expect(root().querySelector('.record__alerts [role="alert"]')).toBeNull();
    });

    it('reads the details in a detail grid, with one labelled value per field', async () => {
      await open(['RECEPCION']);
      (await expectRequest('GET', URL_OF_ANA)).flush(ANA);
      await shows(NAME);

      const grid = root().querySelector('app-detail-grid.record__details')!;
      expect([...grid.querySelectorAll('dt')].map((label) => label.textContent?.trim())).toEqual([
        es.patients.form.givenName,
        es.patients.form.familyName,
        es.patients.form.birthDate,
        es.patients.form.sex,
        es.patients.form.nationalId,
        es.patients.form.phone,
        es.patients.form.email,
        es.patients.form.addressLine,
        es.patients.form.preferredLanguage,
      ]);
      expect(grid.querySelector('dl')).not.toBeNull();
    });
  });
});
