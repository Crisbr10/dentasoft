import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { PatientRecord } from './patient-record';

const API = 'https://api.dentasoft.test';

/** Invented people: every text of their records carries their name, so a mix-up shows. */
interface Person {
  readonly id: string;
  readonly name: string;
}
const ANA: Person = { id: '0190a1b2-0000-7000-8000-000000000001', name: 'Ana' };
const EVA: Person = { id: '0190a1b2-0000-7000-8000-000000000002', name: 'Eva' };

const patientUrl = ({ id }: Person): string => `${API}/api/v1/clinic/patients/${id}`;

/** What the backend answers about a person, by the end of the address. */
function answerOf({ id, name }: Person, path: string): object | null {
  const at = '2026-11-20T09:00:00Z';
  switch (path) {
    case '':
      return { id, givenName: name, familyName: 'Prueba', recordNumber: 1, version: 1 };
    case '/clinical':
      return {
        allergyStatus: 'ALLERGIES',
        allergies: [{ id: 'a1', substance: `Alergia de ${name}`, severity: 'SEVERE', version: 1 }],
        medicalHistory: { conditions: `Antecedente de ${name}`, version: 1 },
      };
    case '/clinical/history':
      return {
        allergies: [],
        medicalHistory: [{ version: 0, change: 'CREATED', conditions: `Cambio de ${name}` }],
      };
    case '/consents':
      return {
        patientId: id,
        // Ana accepted the reminders and Eva did not.
        consents: [
          { purpose: 'APPOINTMENT_REMINDERS', channel: 'EMAIL', allowed: name === ANA.name },
          { purpose: 'MARKETING', channel: 'EMAIL', allowed: false },
        ],
      };
    case '/consents/history':
      return name === ANA.name
        ? [
            {
              id: 'c1',
              purpose: 'MARKETING',
              channel: 'SMS',
              action: 'GRANTED',
              obtainedVia: 'TABLET',
              recordedAt: at,
            },
          ]
        : [];
    case '/documents':
      return [
        {
          id: 'd1',
          originalName: `Documento de ${name}.pdf`,
          category: 'CONSENT',
          contentType: 'application/pdf',
          scanStatus: 'CLEAN',
          createdAt: at,
        },
      ];
    case '/legal-holds':
      return [{ id: 'h1', reason: 'CLAIM', note: `Retención de ${name}`, createdAt: at }];
    default:
      return null;
  }
}

const LEGAL_TEXTS = [
  { id: 't1', purpose: 'MARKETING', language: 'es', version: 1, body: 'Texto legal inventado.' },
];

describe('PatientRecord when the patient of the address changes (#293)', () => {
  let harness: RouterTestingHarness;
  let http: HttpTestingController;

  beforeEach(async () => {
    const roles = signal<readonly ClinicRole[]>(['ADMIN_CLINICA', 'ODONTOLOGO', 'RECEPCION']);
    TestBed.configureTestingModule({
      imports: [translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'pacientes/:id', component: PatientRecord }]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        {
          provide: RuntimeConfigStore,
          useValue: { config: { storageUrl: 'https://s3.dentasoft.test' } },
        },
        { provide: ActiveClinic, useValue: { roles, id: signal('clinic-1') } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    const open = http.match((each) => !each.url.endsWith('.svg'));
    expect(open.map((each) => each.request.url)).toEqual([]);
  });

  const root = (): HTMLElement => harness.routeNativeElement as HTMLElement;

  /** Lets an answer go through its promises, and draws the screen. */
  async function settle(): Promise<void> {
    await new Promise((resolve) => setTimeout(resolve));
    await harness.fixture.whenStable();
    harness.detectChanges();
    await harness.fixture.whenStable();
  }

  /** Everything the user can read on the record, with what its fields hold. */
  function screen(): string {
    const fields = [...root().querySelectorAll<HTMLInputElement>('input, textarea')];
    return [root().textContent, ...fields.map((field) => field.value)].join('|');
  }

  async function go({ id }: Person): Promise<void> {
    await harness.navigateByUrl(`/pacientes/${id}`);
  }

  /** Answers what the screen reads of a person until it asks for nothing more. */
  async function serve(person: Person): Promise<void> {
    for (let quiet = 0; quiet < 2;) {
      await settle();
      const reads = http.match(
        ({ method, url }) =>
          method === 'GET' &&
          (url.startsWith(patientUrl(person)) || url.endsWith('/consent-texts')),
      );
      quiet = reads.length === 0 ? quiet + 1 : 0;
      for (const read of reads) {
        const path = read.request.url.slice(patientUrl(person).length);
        read.flush(
          read.request.url.endsWith('/consent-texts') ? LEGAL_TEXTS : answerOf(person, path),
        );
      }
    }
  }

  async function request(method: string, person: Person, path: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await settle();
      found = http.match((req) => req.method === method && req.url === patientUrl(person) + path);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function press(text: string, within: () => ParentNode = root): Promise<void> {
    let found: HTMLElement | undefined;
    await vi.waitFor(async () => {
      await settle();
      found = [...within().querySelectorAll<HTMLElement>('button, [role="tab"]')].find(
        (each) => each.textContent?.trim() === text,
      );
      expect(found).toBeDefined();
    });
    found!.click();
    await settle();
  }

  function type(selector: string, value: string): void {
    const field = root().querySelector<HTMLInputElement>(selector)!;
    field.value = value;
    field.dispatchEvent(new Event('input'));
  }

  const topDialog = (): HTMLElement | undefined =>
    [...document.querySelectorAll<HTMLElement>('mat-dialog-container')].at(-1);

  /** Chooses a reason in the dialog, if it asks for one, and confirms. */
  async function confirmDialog(reason: string, confirm: string): Promise<void> {
    await vi.waitFor(() => expect(topDialog()?.textContent).toContain(confirm));
    topDialog()!.querySelector<HTMLInputElement>(`input[value="${reason}"]`)!.click();
    await press(confirm, () => topDialog()!);
  }

  const openTab = async (tab: keyof typeof es.patients.tabs): Promise<void> =>
    press(es.patients.tabs[tab]);

  /** Each request a record sends: how Ana's is left waiting, and what Eva's screen has open. */
  interface Case {
    readonly name: string;
    readonly tab?: keyof typeof es.patients.tabs;
    /** What to press in the tab to see the data, on both records. */
    readonly show?: string;
    /** Sends Ana's request, once her tab is open. */
    readonly send?: () => Promise<void>;
    readonly method?: string;
    readonly path: string;
    /** What a change answers; a read answers Ana's data. */
    readonly answer?: object | null;
  }

  const clinical = es.patients.clinical;
  const CASES: Case[] = [
    {
      name: 'the clinical data read again after a change',
      tab: 'clinical',
      send: async () => {
        type('.allergy-add [formcontrolname="substance"]', 'Látex');
        await press(clinical.allergies.add);
        (await request('POST', ANA, '/allergies')).flush({ id: 'a2' });
      },
      path: '/clinical',
    },
    {
      name: 'the history of clinical changes',
      tab: 'clinical',
      show: clinical.changes.show,
      path: '/clinical/history',
    },
    { name: 'the consents', tab: 'consents', path: '/consents' },
    {
      name: 'the history of consents',
      tab: 'consents',
      show: es.patients.consents.history.show,
      path: '/consents/history',
    },
    { name: 'the documents', tab: 'documents', path: '/documents' },
    { name: 'the legal holds', tab: 'legalHolds', path: '/legal-holds' },
    {
      name: 'the details being saved',
      send: async () => {
        await press(es.patients.record.edit);
        type('[formcontrolname="phone"]', '600 000 009');
        await press(es.patients.form.save);
      },
      method: 'PUT',
      path: '',
      answer: answerOf(ANA, ''),
    },
    {
      name: 'an allergy being added',
      tab: 'clinical',
      send: async () => {
        type('.allergy-add [formcontrolname="substance"]', 'Látex');
        await press(clinical.allergies.add);
      },
      method: 'POST',
      path: '/allergies',
      answer: { id: 'a2' },
    },
    {
      name: 'the medical history being saved',
      tab: 'clinical',
      send: async () => {
        type('[formcontrolname="conditions"]', 'Escrito para Ana');
        await press(clinical.history.save);
      },
      method: 'PUT',
      path: '/medical-history',
      answer: { conditions: 'Escrito para Ana', version: 2 },
    },
    {
      name: 'a consent being recorded',
      tab: 'consents',
      send: async () => {
        await press(es.patients.consents.grant.action);
        await confirmDialog('PAPER', es.patients.consents.grant.confirm);
      },
      method: 'POST',
      path: '/consents/grants',
      answer: {},
    },
    {
      name: 'a legal hold being placed',
      tab: 'legalHolds',
      send: async () => {
        root().querySelector<HTMLInputElement>('.legal-holds__form input[value="CLAIM"]')!.click();
        type('.legal-holds__form textarea', 'Escrito para Ana');
        await press(es.patients.legalHolds.place.save);
      },
      method: 'POST',
      path: '/legal-holds',
      answer: { id: 'h2', reason: 'CLAIM', note: 'Escrito para Ana' },
    },
  ];

  /** Opens a tab, answering what it reads except the request of the case, which is returned. */
  async function leaveWaiting(testCase: Case): Promise<TestRequest> {
    if (testCase.tab) {
      await openTab(testCase.tab);
    }
    if (testCase.send) {
      await serve(ANA);
      await testCase.send();
    } else if (testCase.show) {
      await serve(ANA);
      await press(testCase.show);
    }
    return request(testCase.method ?? 'GET', ANA, testCase.path);
  }

  describe.each(CASES)('$name', (testCase) => {
    it.each([
      ['answer', 200],
      ['failure', 500],
    ])('its late %s never lands on the other record', async (_, status) => {
      await go(ANA);
      await serve(ANA);
      const late = await leaveWaiting(testCase);

      await go(EVA);
      expect(screen()).not.toMatch(/\bAna\b/);
      await serve(EVA);
      if (testCase.tab) {
        await openTab(testCase.tab);
        await serve(EVA);
      }
      if (testCase.show) {
        await press(testCase.show);
        await serve(EVA);
      }
      const before = screen();
      expect(before).toContain('Prueba, Eva');
      expect(before).not.toMatch(/\bAna\b/);

      if (!late.cancelled) {
        if (status === 200) {
          late.flush(testCase.answer ?? answerOf(ANA, testCase.path));
        } else {
          late.flush(null, { status, statusText: 'Late' });
        }
      }
      await settle();

      expect(screen()).toBe(before);
      // Nor does it ask for anything more, of either of them.
      expect(http.match(() => true).map((each) => each.request.url)).toEqual([]);
    });
  });

  describe.each([
    ['patient', ''],
    ['clinical data', '/clinical'],
  ])('the %s, still loading', (_, path) => {
    it.each([
      ['answer', 200],
      ['failure', 500],
    ])('its late %s never lands on the other record', async (_kind, status) => {
      await go(ANA);
      if (path !== '') {
        // Asked for once the patient is known to be active.
        (await request('GET', ANA, '')).flush(answerOf(ANA, ''));
      }
      const late = await request('GET', ANA, path);
      await serve(ANA);

      await go(EVA);
      await serve(EVA);
      const before = screen();
      expect(before).toContain('Prueba, Eva');
      expect(before).toContain('Alergia de Eva');

      if (status === 200) {
        late.flush(answerOf(ANA, path));
      } else {
        late.flush(null, { status, statusText: 'Late' });
      }
      await settle();
      expect(screen()).toBe(before);
    });
  });

  it('drops an old answer of the same patient, left and opened again', async () => {
    await go(ANA);
    const old = await request('GET', ANA, '');
    await serve(ANA);
    await go(EVA);
    await serve(EVA);
    await go(ANA);
    await serve(ANA);

    old.flush({ ...answerOf(ANA, ''), familyName: 'Antigua' });
    await settle();
    expect(screen()).toContain('Prueba, Ana');
    expect(screen()).not.toContain('Antigua');
  });

  it('shows nothing of the previous patient while the next one loads', async () => {
    await go(ANA);
    await serve(ANA);
    await openTab('clinical');
    await serve(ANA);
    expect(screen()).toContain('Alergia de Ana');
    expect(screen()).toContain('Antecedente de Ana');

    await go(EVA);
    expect(screen()).not.toMatch(/\bAna\b/);
    expect(root().querySelector('mat-tab-group, app-allergy-alert')).toBeNull();

    // The details arrive before the allergies: the alert waits for them, without Ana's.
    (await request('GET', EVA, '')).flush(answerOf(EVA, ''));
    await settle();
    expect(screen()).toContain('Prueba, Eva');
    expect(screen()).not.toMatch(/\bAna\b/);
    await serve(EVA);
    expect(screen()).toContain('Alergia de Eva');
  });

  it('starts a record anew even if its answer arrives before the screen is drawn', async () => {
    await go(ANA);
    await serve(ANA);
    await openTab('legalHolds');
    await serve(ANA);
    type('.legal-holds__form textarea', 'Escrito para Ana');

    // Not through the harness, which draws the screen after navigating.
    await TestBed.inject(Router).navigateByUrl(`/pacientes/${EVA.id}`);
    http.expectOne(patientUrl(EVA)).flush(answerOf(EVA, ''));
    await serve(EVA);
    await openTab('legalHolds');
    await serve(EVA);

    expect(screen()).toContain('Retención de Eva');
    expect(screen()).not.toContain('Escrito para Ana');
  });

  describe('a dialog left open', () => {
    /** What opens each one, and what it says: its container is there before its content. */
    const DIALOGS: [string, string, () => Promise<void>][] = [
      [
        'to withdraw an allergy',
        es.patients.clinical.allergies.withdrawal.title,
        async () => {
          await openTab('clinical');
          await serve(ANA);
          root().querySelector<HTMLElement>('[data-allergy="a1"] button:last-of-type')!.click();
        },
      ],
      [
        'to record a consent',
        es.patients.consents.grant.title,
        async () => {
          await openTab('consents');
          await serve(ANA);
          await press(es.patients.consents.grant.action);
        },
      ],
      [
        'to deactivate the patient',
        es.patients.deactivation.title,
        async () => {
          await press(es.patients.deactivation.action);
          (await request('GET', ANA, '/pending-appointments')).flush({ timeZone: 'Europe/Madrid' });
        },
      ],
      [
        'with a document',
        'Documento de Ana.pdf',
        async () => {
          await openTab('documents');
          await serve(ANA);
          root().querySelector<HTMLElement>('[data-view]')!.click();
          await settle();
          http
            .expectOne(({ url }) => url.includes('/documents/d1/'))
            .flush(null, { status: 500, statusText: 'Error' });
        },
      ],
    ];

    it.each(DIALOGS)('%s closes, and sends nothing', async (_, title, open) => {
      await go(ANA);
      await serve(ANA);
      await open();
      await vi.waitFor(() => expect(topDialog()?.textContent).toContain(title));

      await go(EVA);
      await serve(EVA);
      await vi.waitFor(async () => {
        await settle();
        expect(topDialog()).toBeUndefined();
      });
      expect(http.match(() => true).map((each) => each.request.url)).toEqual([]);
      expect(screen()).toContain('Prueba, Eva');
    });
  });

  it('leaves the actions of the next record free while one of the previous is under way', async () => {
    const deactivate = async (person: Person): Promise<TestRequest> => {
      await press(es.patients.deactivation.action);
      (await request('GET', person, '/pending-appointments')).flush({ timeZone: 'Europe/Madrid' });
      await confirmDialog('DUPLICATE', es.patients.deactivation.confirm);
      return request('POST', person, '/deactivation');
    };
    await go(ANA);
    await serve(ANA);
    const late = await deactivate(ANA);

    await go(EVA);
    await serve(EVA);
    const current = await deactivate(EVA);
    late.flush(null, { status: 500, statusText: 'Late' });
    await settle();

    // Eva's is still running: the end of Ana's neither frees the button nor shows its failure.
    const button = [...root().querySelectorAll('button')].find(
      (each) => each.textContent?.trim() === es.patients.deactivation.action,
    )!;
    expect(button.disabled).toBe(true);
    expect(screen()).not.toContain(es.forms.unexpected);
    current.flush(null, { status: 204, statusText: 'No Content' });
    await serve(EVA);
    expect(screen()).toContain(es.patients.record.deactivated);
  });
});
