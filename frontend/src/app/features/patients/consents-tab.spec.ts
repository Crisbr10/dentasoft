import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { WritableSignal, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PatientConsents } from '../../api/models/patient-consents';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { ConsentsTab } from './consents-tab';

const API = 'https://api.dentasoft.test';
const BASE = `${API}/api/v1/clinic/patients/p-1/consents`;
const TEXTS = `${API}/api/v1/clinic/consent-texts`;

const STATUSES: PatientConsents = {
  patientId: 'p-1',
  consents: [
    {
      purpose: 'APPOINTMENT_REMINDERS',
      channel: 'EMAIL',
      allowed: true,
      current: {
        action: 'GRANTED',
        obtainedVia: 'PAPER',
        recordedAt: '2026-11-20T09:00:00Z',
      },
    },
    { purpose: 'APPOINTMENT_REMINDERS', channel: 'SMS', allowed: false },
    { purpose: 'MARKETING', channel: 'EMAIL', allowed: false },
  ],
};

// Invented texts: Spanish and English versions of the reminders' text; none for marketing.
const LEGAL_TEXTS = [
  { id: 't-en', purpose: 'APPOINTMENT_REMINDERS', language: 'en', version: 1, body: 'Reminders.' },
  {
    id: 't-es',
    purpose: 'APPOINTMENT_REMINDERS',
    language: 'es',
    version: 3,
    body: 'Recordatorios.',
  },
];

describe('ConsentsTab', () => {
  let fixture: ComponentFixture<ConsentsTab>;
  let http: HttpTestingController;
  let roles: WritableSignal<readonly ClinicRole[]>;

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    TestBed.configureTestingModule({
      imports: [ConsentsTab, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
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
    return fixture.nativeElement as HTMLElement;
  }

  async function settle(): Promise<void> {
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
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

  async function shows(text: string): Promise<void> {
    await vi.waitFor(async () => {
      await settle();
      expect(root().textContent).toContain(text);
    });
  }

  async function render(held: readonly ClinicRole[], language = 'es'): Promise<void> {
    roles.set(held);
    fixture = TestBed.createComponent(ConsentsTab);
    fixture.componentRef.setInput('patientId', 'p-1');
    fixture.componentRef.setInput('language', language);
    fixture.detectChanges();
    (await expectRequest('GET', BASE)).flush(STATUSES);
    if (held.includes('RECEPCION')) {
      (await expectRequest('GET', TEXTS)).flush(LEGAL_TEXTS);
    }
    await shows(es.patients.consents.purposes.APPOINTMENT_REMINDERS);
  }

  function row(key: string): HTMLElement {
    return root().querySelector(`[data-consent="${key}"]`) as HTMLElement;
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  function choose(value: string): void {
    [...document.querySelectorAll<HTMLInputElement>('input[type="radio"]')]
      .find((radio) => radio.value === value)!
      .click();
  }

  it('shows each purpose and channel with its status and how it was obtained', async () => {
    await render(['RECEPCION']);

    const allowed = row('APPOINTMENT_REMINDERS-EMAIL');
    expect(allowed.textContent).toContain(es.patients.consents.allowed);
    expect(allowed.textContent).toContain('Desde el 20/11/2026 · En papel');
    expect(allowed.querySelector('button')?.getAttribute('aria-label')).toBe(
      'Revocar el consentimiento para Recordatorios de citas por Correo electrónico',
    );
    expect(row('APPOINTMENT_REMINDERS-SMS').textContent).toContain(es.patients.consents.notAllowed);
    expect(row('MARKETING-EMAIL').textContent).toContain(es.patients.consents.noText);
    expect(row('MARKETING-EMAIL').querySelector('button')).toBeNull();
  });

  it('records a consent with the legal text in the patient’s language', async () => {
    await render(['RECEPCION']);

    row('APPOINTMENT_REMINDERS-SMS').querySelector('button')!.click();
    await dialogButton('.reason-dialog__confirm');
    expect(document.querySelector('.reason-dialog__message')?.textContent).toContain(
      'Recordatorios.',
    );
    choose('IN_PERSON');
    (await dialogButton('.reason-dialog__confirm')).click();

    const grant = await expectRequest('POST', `${BASE}/grants`);
    expect(grant.request.body).toEqual({
      purpose: 'APPOINTMENT_REMINDERS',
      channel: 'SMS',
      obtainedVia: 'IN_PERSON',
      consentTextId: 't-es',
    });
    grant.flush({ id: 'r1', action: 'GRANTED' });
    (await expectRequest('GET', BASE)).flush(STATUSES);
    await shows(es.patients.consents.granted);
  });

  it('records a revocation with how it was communicated', async () => {
    await render(['RECEPCION']);

    row('APPOINTMENT_REMINDERS-EMAIL').querySelector('button')!.click();
    await dialogButton('.reason-dialog__confirm');
    choose('PHONE');
    (await dialogButton('.reason-dialog__confirm')).click();

    const revocation = await expectRequest('POST', `${BASE}/revocations`);
    expect(revocation.request.body).toEqual({
      purpose: 'APPOINTMENT_REMINDERS',
      channel: 'EMAIL',
      obtainedVia: 'PHONE',
    });
    revocation.flush({ id: 'r2', action: 'REVOKED' });
    (await expectRequest('GET', BASE)).flush(STATUSES);
    await shows(es.patients.consents.revoked);
  });

  it('lets FACTURACION revoke but not record a consent, without reading the legal texts', async () => {
    await render(['FACTURACION']);

    expect(http.match((req) => req.url === TEXTS)).toEqual([]);
    expect(row('APPOINTMENT_REMINDERS-EMAIL').querySelector('button')).not.toBeNull();
    expect(row('APPOINTMENT_REMINDERS-SMS').querySelector('button')).toBeNull();
  });

  it('explains why the backend refused a consent', async () => {
    await render(['RECEPCION']);

    row('APPOINTMENT_REMINDERS-SMS').querySelector('button')!.click();
    await dialogButton('.reason-dialog__confirm');
    choose('PAPER');
    (await dialogButton('.reason-dialog__confirm')).click();
    (await expectRequest('POST', `${BASE}/grants`)).flush(
      {
        title: 'Falta el tutor',
        detail: 'El paciente es menor de 14 años: debe consentir su tutor.',
      },
      { status: 422, statusText: 'Unprocessable Entity' },
    );

    await shows('El paciente es menor de 14 años: debe consentir su tutor.');
    expect(root().querySelector('[role="alert"]')).not.toBeNull();
  });

  it('loads the history only when asked', async () => {
    await render(['RECEPCION']);
    expect(http.match((req) => req.url === `${BASE}/history`)).toEqual([]);

    [...root().querySelectorAll<HTMLButtonElement>('button')]
      .find((found) => found.textContent?.trim() === es.patients.consents.history.show)!
      .click();
    (await expectRequest('GET', `${BASE}/history`)).flush([
      {
        id: 'r1',
        action: 'GRANTED',
        purpose: 'MARKETING',
        channel: 'WHATSAPP',
        obtainedVia: 'TABLET',
        recordedAt: '2026-10-01T08:30:00Z',
      },
    ]);
    await shows(es.patients.consents.via.TABLET);
    const record = root().querySelector('[aria-labelledby="consents-history-title"] tbody tr');
    expect(record?.textContent).toContain(es.patients.consents.history.actions.GRANTED);
    expect(record?.textContent).toContain('01/10/2026');
  });

  it('shows a failure to load with a retry', async () => {
    roles.set(['RECEPCION']);
    fixture = TestBed.createComponent(ConsentsTab);
    fixture.componentRef.setInput('patientId', 'p-1');
    fixture.detectChanges();
    (await expectRequest('GET', BASE)).flush(null, { status: 500, statusText: 'Error' });
    (await expectRequest('GET', TEXTS)).flush(LEGAL_TEXTS);
    await shows(es.states.failed);
  });
  it('never grants a purpose the clinic does not offer, but still revokes its grant', async () => {
    roles.set(['RECEPCION']);
    fixture = TestBed.createComponent(ConsentsTab);
    fixture.componentRef.setInput('patientId', 'p-1');
    fixture.detectChanges();
    (await expectRequest('GET', BASE)).flush({
      patientId: 'p-1',
      consents: [
        {
          purpose: 'MARKETING',
          channel: 'EMAIL',
          allowed: false,
          offered: false,
          current: { action: 'GRANTED', obtainedVia: 'PAPER', recordedAt: '2026-11-20T09:00:00Z' },
        },
        { purpose: 'MARKETING', channel: 'SMS', allowed: false, offered: false },
        { purpose: 'APPOINTMENT_REMINDERS', channel: 'SMS', allowed: false, offered: true },
      ],
    } satisfies PatientConsents);
    (await expectRequest('GET', TEXTS)).flush([
      ...LEGAL_TEXTS,
      { id: 't-m', purpose: 'MARKETING', language: 'es', version: 1, body: 'Publicidad.' },
    ]);
    await shows(es.patients.consents.notOffered);

    const granted = row('MARKETING-EMAIL');
    expect(granted.textContent).toContain(es.patients.consents.notAllowed);
    expect(granted.textContent).toContain(es.patients.consents.notOffered);
    expect(granted.querySelector('button')?.textContent).toContain(
      es.patients.consents.revoke.action,
    );
    expect(row('MARKETING-SMS').querySelector('button')).toBeNull();
    expect(row('APPOINTMENT_REMINDERS-SMS').querySelector('button')?.textContent).toContain(
      es.patients.consents.grant.action,
    );
    expect(row('APPOINTMENT_REMINDERS-SMS').textContent).not.toContain(
      es.patients.consents.notOffered,
    );
  });

  it('hides the header of the actions column with the shared visually-hidden class', async () => {
    await render(['RECEPCION']);

    const headers = [...root().querySelectorAll('section table thead th')].slice(0, 4);
    const hidden = headers.at(-1)!.querySelector('span')!;
    expect(hidden.classList.contains('cdk-visually-hidden')).toBe(true);
    expect(hidden.textContent?.trim()).toBe(es.patients.consents.actions);
    expect(root().querySelector('.consents__hidden')).toBeNull();
  });
});
