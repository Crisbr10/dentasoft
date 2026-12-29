import { Location } from '@angular/common';
import { HttpEventType, provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { PageExit } from '../../core/leaving/page-exit';
import { askReason } from '../../shared/dialogs/reason-dialog';
import { PATIENTS_ROUTES } from './patients.routes';

const API = 'https://api.dentasoft.test';
const PATIENTS = `${API}/api/v1/clinic/patients`;

// Invented people.
const ANA = { id: '0190a1b2-0000-7000-8000-000000000001', name: 'Ana' };
const EVA = { id: '0190a1b2-0000-7000-8000-000000000002', name: 'Eva' };
type Person = typeof ANA;

@Component({
  selector: 'app-other-page',
  template: '',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class OtherPage {}

function answerOf({ id, name }: Person, path: string): object {
  switch (path) {
    case '':
      return { id, givenName: name, familyName: 'Prueba', recordNumber: 1, version: 1 };
    case '/clinical':
      return {
        allergyStatus: 'ALLERGIES',
        allergies: [{ id: 'a1', substance: 'Látex', severity: 'SEVERE', version: 1 }],
        medicalHistory: { conditions: 'Ninguno', version: 1 },
      };
    case '/clinical/history':
      return { allergies: [], medicalHistory: [] };
    case '/consents':
      return {
        patientId: id,
        consents: [{ purpose: 'MARKETING', channel: 'EMAIL', allowed: true }],
      };
    default:
      return [];
  }
}

describe('Leaving a patient with something unsaved (#296)', () => {
  let harness: RouterTestingHarness;
  let http: HttpTestingController;
  let router: Router;

  // The screens load on demand: the first test would pay for all of them.
  beforeAll(async () => {
    await Promise.all([import('./patient-record'), import('./patient-create')]);
  }, 30_000);

  beforeEach(async () => {
    const roles = signal<readonly ClinicRole[]>(['ADMIN_CLINICA', 'ODONTOLOGO', 'RECEPCION']);
    TestBed.configureTestingModule({
      imports: [translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([
          // The guard of the role is not what is tested here.
          {
            path: 'pacientes',
            children: PATIENTS_ROUTES.map((area) => ({
              ...area,
              children: area.children?.map((route) => ({ ...route, canActivate: [] })),
            })),
          },
          { path: 'agenda', component: OtherPage },
        ]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        {
          provide: RuntimeConfigStore,
          useValue: { config: { storageUrl: 'https://s3.dentasoft.test' } },
        },
        { provide: ActiveClinic, useValue: { roles, id: signal('clinic-1') } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    harness = await RouterTestingHarness.create();
  });

  afterEach(async () => {
    TestBed.inject(MatDialog).closeAll();
    await tick();
  });

  const root = (): HTMLElement => harness.fixture.nativeElement as HTMLElement;
  const url = (): string => router.url;
  const dialogs = (): HTMLElement[] => [
    ...document.querySelectorAll<HTMLElement>('mat-dialog-container'),
  ];
  const question = (): string => dialogs().at(-1)?.textContent ?? '';

  /** Not `whenStable`: the application is not stable while a navigation waits for the user. */
  async function tick(times = 6): Promise<void> {
    for (let i = 0; i < times; i++) {
      await new Promise((resolve) => setTimeout(resolve));
      harness.fixture.detectChanges();
    }
  }

  /** Answers what the screen reads of a person; says which reads there were. */
  async function serve(person: Person): Promise<string[]> {
    const read: string[] = [];
    for (let quiet = 0; quiet < 3;) {
      await tick(2);
      const found = http.match(
        ({ method, url: address }) =>
          method === 'GET' &&
          (address.startsWith(`${PATIENTS}/${person.id}`) || address.endsWith('/consent-texts')),
      );
      quiet = found.length === 0 ? quiet + 1 : 0;
      for (const each of found) {
        const path = each.request.url.slice(`${PATIENTS}/${person.id}`.length);
        read.push(path);
        each.flush(each.request.url.endsWith('/consent-texts') ? [] : answerOf(person, path));
      }
    }
    return read;
  }

  const readsOf = (person: Person): number =>
    http.match((each) => each.url.startsWith(`${PATIENTS}/${person.id}`)).length;

  async function open(person: Person): Promise<void> {
    void router.navigateByUrl(`/pacientes/${person.id}`);
    await vi.waitFor(async () => {
      await serve(person);
      expect(root().textContent).toContain(person.name);
    }, 3_000);
  }

  function button(text: string, within: ParentNode = root()): HTMLElement {
    const found = [...within.querySelectorAll<HTMLElement>('button, [role="tab"]')].find(
      (each) => each.textContent?.trim() === text,
    );
    if (!found) {
      throw new Error(`No button «${text}»`);
    }
    return found;
  }

  async function press(text: string): Promise<void> {
    button(text).click();
    await tick();
  }

  async function answer(text: string): Promise<void> {
    const asked = dialogs().at(-1);
    button(text, asked).click();
    await vi.waitFor(async () => {
      await tick();
      expect(asked?.isConnected).toBe(false);
    });
  }

  function type(selector: string, value: string): void {
    const field = root().querySelector<HTMLInputElement>(selector)!;
    field.value = value;
    field.dispatchEvent(new Event('input'));
  }

  const fieldValue = (selector: string): string | undefined =>
    root().querySelector<HTMLInputElement>(selector)?.value;

  const openTab = async (tab: keyof typeof es.patients.tabs): Promise<string[]> => {
    await press(es.patients.tabs[tab]);
    return serve(ANA);
  };
  const currentTab = (): string | undefined =>
    root().querySelector('[role="tab"][aria-selected="true"]')?.textContent?.trim();

  function sent(method: string, path: string): TestRequest {
    return http.expectOne((each) => each.method === method && each.url === `${PATIENTS}${path}`);
  }

  async function goTo(address: string): Promise<void> {
    void router.navigateByUrl(address);
    await tick();
  }
  const goToEva = (): Promise<void> => goTo(`/pacientes/${EVA.id}`);

  function closesQuietly(): boolean {
    return window.dispatchEvent(new Event('beforeunload', { cancelable: true }));
  }

  const texts = es.forms.unsaved;
  const HISTORY = '[formcontrolname="conditions"]';
  const NOTE = 'app-legal-holds-tab [formcontrolname="note"]';

  function chooseFile(name: string): void {
    const input = root().querySelector<HTMLInputElement>('app-documents-tab input[type="file"]')!;
    Object.defineProperty(input, 'files', {
      configurable: true,
      value: [new File(['x'], name, { type: 'application/pdf' })],
    });
    input.dispatchEvent(new Event('change'));
  }

  async function startUpload(): Promise<TestRequest> {
    await openTab('documents');
    root()
      .querySelector<HTMLElement>('app-documents-tab .documents__upload .mat-mdc-select-trigger')!
      .click();
    await tick();
    document.querySelector<HTMLElement>('.mat-mdc-select-panel mat-option')!.click();
    await tick();
    chooseFile('informe-inventado.pdf');
    await tick();
    return sent('POST', `/${ANA.id}/documents`);
  }

  describe('unsaved changes', () => {
    const CHANGES: { what: string; section: keyof typeof es.patients.tabs; make: () => unknown }[] =
      [
        {
          what: 'the details',
          section: 'details',
          make: async () => {
            await press(es.patients.record.edit);
            type('app-patient-form [formcontrolname="givenName"]', 'Secreto');
          },
        },
        {
          what: 'the medical history',
          section: 'clinical',
          make: async () => {
            await openTab('clinical');
            type(HISTORY, 'Secreto');
          },
        },
        {
          what: 'a new allergy',
          section: 'clinical',
          make: async () => {
            await openTab('clinical');
            type('.allergy-add [formcontrolname="substance"]', 'Secreto');
          },
        },
        {
          what: 'an allergy being edited',
          section: 'clinical',
          make: async () => {
            await openTab('clinical');
            await press(es.patients.clinical.allergies.edit);
            type('.allergy-edit [formcontrolname="notes"]', 'Secreto');
          },
        },
        {
          what: 'the note of a legal hold',
          section: 'legalHolds',
          make: async () => {
            await openTab('legalHolds');
            type(NOTE, 'Secreto');
          },
        },
        { what: 'a document being uploaded', section: 'documents', make: () => startUpload() },
      ];

    for (const { what, section, make } of CHANGES) {
      it(`asks for ${what}, naming its section and never what was typed`, async () => {
        await open(ANA);
        await make();
        expect(closesQuietly()).toBe(false);

        await goToEva();

        expect(dialogs()).toHaveLength(1);
        expect(question()).toContain(texts.title);
        expect(question()).toContain(es.patients.tabs[section]);
        expect(question()).not.toContain('Secreto');
        expect(question()).not.toContain(ANA.name);
      });
    }

    it('does not ask when nothing changed, nor for the closed form of an allergy', async () => {
      await open(ANA);
      await openTab('clinical');
      await press(es.patients.clinical.allergies.edit);
      type('.allergy-edit [formcontrolname="notes"]', 'x');
      await press(es.dialogs.cancel);
      expect(closesQuietly()).toBe(true);

      await goToEva();

      expect(dialogs()).toHaveLength(0);
      expect(url()).toContain(EVA.id);
    });

    it('asks first: until the user agrees the record and its dialogs stay as they were', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      void askReason(TestBed.inject(MatDialog), {
        titleKey: 'patients.deactivation.title',
        messageKey: 'patients.deactivation.message',
        reasons: ['DUPLICATE'],
        reasonKeyPrefix: 'patients.deactivation.reasons.',
        confirmKey: 'patients.deactivation.confirm',
      });
      await tick();

      await goToEva();
      expect(dialogs()).toHaveLength(2);
      expect(url()).toContain(ANA.id);
      expect(fieldValue(HISTORY)).toBe('A medias');
      expect(readsOf(EVA)).toBe(0);

      await answer(es.dialogs.cancel);
      expect(url()).toContain(ANA.id);
      expect(fieldValue(HISTORY)).toBe('A medias');
      expect(readsOf(EVA)).toBe(0);

      await goToEva();
      await answer(texts.leave);
      await vi.waitFor(() => expect(dialogs()).toHaveLength(0));
      expect(url()).toContain(EVA.id);
      expect(root().textContent).not.toContain(ANA.name);
      expect(readsOf(EVA)).toBeGreaterThan(0);
    });

    it('asks once, for the last place chosen', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');

      await goToEva();
      await goTo('/agenda');
      await vi.waitFor(async () => {
        await tick();
        expect(dialogs()).toHaveLength(1);
      });
      await answer(texts.leave);

      expect(url()).toBe('/agenda');
    });

    it('asks on the way back of the browser, and staying keeps the address', async () => {
      router.setUpLocationChangeListener();
      await open(EVA);
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');

      TestBed.inject(Location).back();
      await tick();
      expect(question()).toContain(texts.title);
      await answer(es.dialogs.cancel);

      expect(url()).toContain(ANA.id);
      expect(TestBed.inject(Location).path()).toContain(ANA.id);
      expect(fieldValue(HISTORY)).toBe('A medias');
    });

    it('takes whoever stays to the section with changes', async () => {
      await open(ANA);
      await openTab('legalHolds');
      type(NOTE, 'A medias');
      await openTab('details');

      await goTo('/agenda');
      await answer(es.dialogs.cancel);

      expect(currentTab()).toBe(es.patients.tabs.legalHolds);
      expect(fieldValue(NOTE)).toBe('A medias');
    });

    it('names every section with changes, and does not move whoever is in one of them', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      await openTab('legalHolds');
      type(NOTE, 'A medias');

      await goTo('/agenda');
      expect(question()).toContain(es.patients.tabs.clinical);
      expect(question()).toContain(es.patients.tabs.legalHolds);
      expect(question()).not.toContain(es.patients.tabs.consents);
      await answer(es.dialogs.cancel);

      expect(currentTab()).toBe(es.patients.tabs.legalHolds);
    });
  });

  describe('changing tab', () => {
    it('reads a tab again on coming back to it with nothing unsaved', async () => {
      await open(ANA);
      for (const [tab, path] of [
        ['consents', '/consents'],
        ['documents', '/documents'],
        ['legalHolds', '/legal-holds'],
      ] as const) {
        expect(await openTab(tab)).toContain(path);
        await openTab('details');
        expect(root().querySelector(`app-${tab === 'legalHolds' ? 'legal-holds' : tab}-tab`)).toBe(
          null,
        );
        expect(await openTab(tab)).toContain(path);
        await openTab('details');
      }
    });

    it('keeps a note half written, with the list read again around it', async () => {
      await open(ANA);
      await openTab('legalHolds');
      type(NOTE, 'A medias');
      await openTab('details');
      await press(es.patients.tabs.legalHolds);

      http
        .expectOne(`${PATIENTS}/${ANA.id}/legal-holds`)
        .flush([{ id: 'h9', reason: 'CLAIM', note: 'Puesta por otra persona' }]);
      await tick();

      expect(fieldValue(NOTE)).toBe('A medias');
      expect(root().textContent).toContain('Puesta por otra persona');
      expect(dialogs()).toHaveLength(0);
    });

    it('never shows an old list as current when it cannot be read again, and keeps the note', async () => {
      await open(ANA);
      await openTab('legalHolds');
      type(NOTE, 'A medias');
      await openTab('details');
      await press(es.patients.tabs.legalHolds);
      http
        .expectOne(`${PATIENTS}/${ANA.id}/legal-holds`)
        .flush(null, { status: 503, statusText: 'x' });
      await tick();

      expect(root().querySelector('app-legal-holds-tab table')).toBeNull();
      await goTo('/agenda');
      expect(question()).toContain(es.patients.tabs.legalHolds);
    });

    it('keeps the medical history typed, and saving it still warns of a newer version', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      await openTab('consents');
      await openTab('clinical');
      expect(fieldValue(HISTORY)).toBe('A medias');

      await press(es.patients.clinical.history.save);
      const save = sent('PUT', `/${ANA.id}/medical-history`);
      expect(save.request.body).toMatchObject({ conditions: 'A medias', version: 1 });
      save.flush(
        { type: 'urn:dentasoft:problem:version-conflict' },
        { status: 409, statusText: 'x' },
      );
      await tick();

      expect(root().querySelector('app-version-conflict-notice')).not.toBeNull();
      expect(fieldValue(HISTORY)).toBe('A medias');
    });

    it('does not cancel an upload, and shows on coming back that it failed', async () => {
      await open(ANA);
      const upload = await startUpload();
      upload.event({ type: HttpEventType.UploadProgress, loaded: 1, total: 2 });
      await openTab('details');
      expect(upload.cancelled).toBe(false);

      upload.flush(null, { status: 500, statusText: 'x' });
      await tick();
      expect(await openTab('documents')).toContain('/documents');

      expect(root().querySelector('app-documents-tab')?.textContent).toContain(
        'informe-inventado.pdf',
      );
    });
  });

  describe('a change that failed in a tab the user had left', () => {
    async function failHidden(): Promise<void> {
      await open(ANA);
      await openTab('consents');
      await press(es.patients.consents.revoke.action);
      dialogs().at(-1)!.querySelector<HTMLInputElement>('input[type="radio"]')!.click();
      await answer(es.patients.consents.revoke.confirm);
      const change = http.expectOne((each) => each.method === 'POST');
      await openTab('details');
      change.flush(null, { status: 500, statusText: 'x' });
      await tick();
    }

    it('is told before leaving, and staying shows it', async () => {
      await failHidden();
      expect(closesQuietly()).toBe(false);

      await goTo('/agenda');
      expect(question()).toContain(es.patients.tabs.consents);
      await answer(es.dialogs.cancel);

      expect(currentTab()).toBe(es.patients.tabs.consents);
      await serve(ANA);
      expect(root().querySelector('app-consents-tab')?.textContent).toContain(es.forms.unexpected);
    });

    it('is not asked about once seen', async () => {
      await failHidden();
      await openTab('consents');

      await goTo('/agenda');

      expect(dialogs()).toHaveLength(0);
      expect(url()).toBe('/agenda');
    });
  });

  it('a save that fails after leaving is not asked about on the record of another patient', async () => {
    await open(ANA);
    await openTab('clinical');
    type(HISTORY, 'A medias');
    await press(es.patients.clinical.history.save);
    const save = sent('PUT', `/${ANA.id}/medical-history`);
    await openTab('details');
    await goToEva();
    await answer(texts.saving.leave);
    await serve(EVA);
    save.flush(null, { status: 500, statusText: 'x' });
    await tick();
    expect(TestBed.inject(PageExit).lost()).toHaveLength(1);

    expect(closesQuietly()).toBe(true);
    await goTo('/agenda');
    expect(dialogs()).toHaveLength(0);
    expect(url()).toBe('/agenda');
  });

  describe('a save on its way', () => {
    async function saveHistory(): Promise<TestRequest> {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'Secreto');
      await press(es.patients.clinical.history.save);
      return sent('PUT', `/${ANA.id}/medical-history`);
    }

    it('waits for it and goes on once saved', async () => {
      const save = await saveHistory();
      expect(closesQuietly()).toBe(false);
      await goToEva();
      expect(question()).toContain(texts.saving.title);
      expect(url()).toContain(ANA.id);

      save.flush({ version: 2 });

      await vi.waitFor(async () => {
        await tick();
        expect(url()).toContain(EVA.id);
        expect(dialogs()).toHaveLength(0);
      });
      expect(TestBed.inject(PageExit).lost()).toEqual([]);
    });

    it('still asks for what is left unsaved elsewhere', async () => {
      const save = await saveHistory();
      type('.allergy-add [formcontrolname="substance"]', 'Otro');
      await goToEva();
      save.flush({ version: 2 });

      await vi.waitFor(async () => {
        await tick();
        expect(question()).toContain(texts.title);
      });
      expect(url()).toContain(ANA.id);
    });

    it('stays if it fails, with the error on the screen', async () => {
      const save = await saveHistory();
      await openTab('details');
      await goToEva();
      save.flush(null, { status: 500, statusText: 'x' });

      await vi.waitFor(async () => {
        await tick();
        expect(dialogs()).toHaveLength(0);
      });
      expect(url()).toContain(ANA.id);
      expect(currentTab()).toBe(es.patients.tabs.clinical);
      expect(root().querySelector('app-medical-history-form')?.textContent).toContain(
        es.forms.unexpected,
      );
      expect(TestBed.inject(PageExit).lost()).toEqual([]);
    });

    it('stays if the user prefers to', async () => {
      const save = await saveHistory();
      await goToEva();
      await answer(texts.saving.stay);
      save.flush({ version: 2 });
      await tick();

      expect(url()).toContain(ANA.id);
    });

    for (const [name, status, outcome] of [
      ['refused', 409, 'refused'],
      ['without an answer', 0, 'unsure'],
      ['cut by the proxy', 504, 'unsure'],
    ] as const) {
      it(`leaves without waiting, and a save ${name} is told later without its data`, async () => {
        const save = await saveHistory();
        await goToEva();
        await answer(texts.saving.leave);
        await serve(EVA);
        expect(url()).toContain(EVA.id);

        if (status === 0) {
          save.error(new ProgressEvent('error'));
        } else {
          save.flush(null, { status, statusText: 'x' });
        }
        await tick();

        expect(TestBed.inject(PageExit).lost()).toEqual([
          {
            id: 0,
            subject: 'record',
            outcome,
            link: `/pacientes/${ANA.id}`,
            otherClinic: false,
          },
        ]);
        expect(root().textContent).not.toContain(es.forms.unexpected);
      });
    }

    it('of the previous clinic is told without a link to its record', async () => {
      const save = await saveHistory();
      const exit = TestBed.inject(PageExit);
      const leaving = exit.mayLeave();
      await tick();
      await answer(texts.saving.leave);
      expect(await leaving).toBe(true);
      exit.clinicChanged();
      expect(closesQuietly()).toBe(true);
      save.flush(null, { status: 409, statusText: 'x' });
      await tick();

      expect(exit.lost()).toMatchObject([
        { subject: 'record', outcome: 'refused', link: null, otherClinic: true },
      ]);
    });

    it('says nothing of one that ends well after leaving', async () => {
      const save = await saveHistory();
      await goTo('/agenda');
      await answer(texts.saving.leave);
      save.flush({ version: 2 });
      await tick();

      expect(url()).toBe('/agenda');
      expect(TestBed.inject(PageExit).lost()).toEqual([]);
    });

    it('is noted for the actions of the record too, such as deactivating', async () => {
      await open(ANA);
      await press(es.patients.deactivation.action);
      http
        .expectOne((each) => each.url.endsWith('/pending-appointments'))
        .flush({ appointments: [], underWay: [], timeZone: 'Europe/Madrid' });
      await tick();
      dialogs().at(-1)!.querySelector<HTMLInputElement>('input[value="DUPLICATE"]')!.click();
      await answer(es.patients.deactivation.confirm);
      const save = http.expectOne((each) => each.method === 'POST');

      await goTo('/agenda');
      await answer(texts.saving.leave);
      save.flush(null, { status: 500, statusText: 'x' });
      await tick();

      expect(TestBed.inject(PageExit).lost()).toHaveLength(1);
    });
  });

  describe('a session that ends by itself', () => {
    it('neither asks nor waits, on the page or when the browser leaves it', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      await press(es.patients.clinical.history.save);
      const save = sent('PUT', `/${ANA.id}/medical-history`);

      TestBed.inject(PageExit).end();

      expect(closesQuietly()).toBe(true);
      await goTo('/agenda');
      expect(dialogs()).toHaveLength(0);
      expect(url()).toBe('/agenda');
      save.flush(null, { status: 401, statusText: 'x' });
      await tick();
      expect(TestBed.inject(PageExit).lost()).toEqual([]);
    });

    it('closes the question that was on the screen', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      await goToEva();
      expect(dialogs()).toHaveLength(1);

      TestBed.inject(PageExit).end();

      await vi.waitFor(async () => {
        await tick();
        expect(dialogs()).toHaveLength(0);
      });
    });
  });

  describe('what was going to happen next', () => {
    it('does not ask to deactivate the patient on another screen', async () => {
      await open(ANA);
      await press(es.patients.deactivation.action);
      const pending = http.expectOne((each) => each.url.endsWith('/pending-appointments'));
      await goTo('/agenda');
      expect(url()).toBe('/agenda');
      pending.flush({ appointments: [], underWay: [], timeZone: 'Europe/Madrid' });
      await tick();

      expect(dialogs()).toHaveLength(0);
    });

    it('nor over the question, or once the save it waited for ends', async () => {
      await open(ANA);
      await openTab('clinical');
      await press(es.patients.deactivation.action);
      const pending = http.expectOne((each) => each.url.endsWith('/pending-appointments'));
      type(HISTORY, 'A medias');
      await press(es.patients.clinical.history.save);
      const save = sent('PUT', `/${ANA.id}/medical-history`);
      await goTo('/agenda');
      pending.flush({ appointments: [], underWay: [], timeZone: 'Europe/Madrid' });
      await tick();
      expect(dialogs()).toHaveLength(1);
      expect(question()).toContain(texts.saving.title);

      save.flush({ version: 2 });
      await vi.waitFor(async () => {
        await tick();
        expect(url()).toBe('/agenda');
      });
      await tick();
      expect(dialogs()).toHaveLength(0);
    });

    it('nor if the user stays with it unsaved: the record says why', async () => {
      await open(ANA);
      await openTab('clinical');
      await press(es.patients.deactivation.action);
      const pending = http.expectOne((each) => each.url.endsWith('/pending-appointments'));
      type(HISTORY, 'A medias');
      await goTo('/agenda');
      pending.flush({ appointments: [], underWay: [], timeZone: 'Europe/Madrid' });
      await answer(es.dialogs.cancel);
      await tick();

      expect(dialogs()).toHaveLength(0);
      expect(root().querySelector('.record__unsaved')?.textContent).toContain(
        es.patients.tabs.clinical,
      );
    });
  });

  describe('deactivating with something unsaved (#302)', () => {
    const notice = (): string => root().querySelector('.record__unsaved')?.textContent ?? '';
    const pendingReads = (): TestRequest[] =>
      http.match((each) => each.url.endsWith('/pending-appointments'));
    const deactivations = (): TestRequest[] =>
      http.match((each) => each.method === 'POST' && each.url.endsWith('/deactivation'));

    async function askToDeactivate(): Promise<void> {
      await press(es.patients.deactivation.action);
      http
        .expectOne((each) => each.url.endsWith('/pending-appointments'))
        .flush({ upcoming: [], underWay: [], unclosed: [], timeZone: 'Europe/Madrid' });
      await tick();
      expect(question()).toContain(es.patients.deactivation.title);
    }

    async function confirmDeactivation(): Promise<void> {
      dialogs().at(-1)!.querySelector<HTMLInputElement>('input[value="DUPLICATE"]')!.click();
      await answer(es.patients.deactivation.confirm);
    }

    function expectRefused(section: keyof typeof es.patients.tabs): void {
      expect(dialogs()).toHaveLength(0);
      expect(notice()).toContain(es.patients.deactivation.unsaved);
      expect(notice()).toContain(es.patients.tabs[section]);
      expect(notice()).not.toContain('A medias');
      expect(deactivations()).toEqual([]);
    }

    it('does not start with the medical history half written, and does once it is saved', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      // From another tab, which is where the draft would go unnoticed.
      await openTab('details');
      await press(es.patients.deactivation.action);

      expect(pendingReads()).toEqual([]);
      expectRefused('clinical');
      expect(fieldValue(HISTORY)).toBe('A medias');

      await openTab('clinical');
      await press(es.patients.clinical.history.save);
      sent('PUT', `/${ANA.id}/medical-history`).flush({ conditions: 'A medias', version: 2 });
      await serve(ANA);
      await askToDeactivate();
      expect(notice()).toBe('');
    });

    it('does not start while something is being saved', async () => {
      await open(ANA);
      await openTab('clinical');
      type(HISTORY, 'A medias');
      await press(es.patients.clinical.history.save);
      const save = sent('PUT', `/${ANA.id}/medical-history`);
      await press(es.patients.deactivation.action);

      expect(pendingReads()).toEqual([]);
      expectRefused('clinical');

      save.flush({ conditions: 'A medias', version: 2 });
      await serve(ANA);
      await askToDeactivate();
    });

    it('checks again before opening the dialog', async () => {
      await open(ANA);
      await openTab('clinical');
      await press(es.patients.deactivation.action);
      const [pending] = pendingReads();
      type(HISTORY, 'A medias');
      pending.flush({ upcoming: [], underWay: [], unclosed: [], timeZone: 'Europe/Madrid' });
      await tick();

      expectRefused('clinical');
    });

    it('checks again before sending it', async () => {
      await open(ANA);
      await openTab('clinical');
      await askToDeactivate();
      type(HISTORY, 'A medias');
      await confirmDeactivation();

      expectRefused('clinical');
      expect(fieldValue(HISTORY)).toBe('A medias');
    });

    it('goes ahead with nothing unsaved, and nothing can be written while it is sent', async () => {
      await open(ANA);
      await openTab('clinical');
      await askToDeactivate();
      await confirmDeactivation();
      const [request] = deactivations();
      const tabs = root().querySelector('.record__tabs')!;
      expect(tabs.hasAttribute('inert')).toBe(true);

      request.flush(null, { status: 204, statusText: 'No Content' });
      await serve(ANA);

      expect(notice()).toBe('');
      expect(root().textContent).toContain(es.patients.record.deactivated);
      expect(tabs.hasAttribute('inert')).toBe(false);
    });
  });

  describe('a new patient', () => {
    async function create(): Promise<TestRequest> {
      void router.navigateByUrl('/pacientes/nuevo');
      await vi.waitFor(async () => {
        await tick();
        expect(root().querySelector('app-patient-form')).not.toBeNull();
      });
      type('[formcontrolname="givenName"]', 'Lucía');
      type('[formcontrolname="familyName"]', 'Inventada');
      await press(es.patients.form.create);
      return http.expectOne((each) => each.url.endsWith('/duplicates'));
    }
    const creations = (): TestRequest[] =>
      http.match((each) => each.method === 'POST' && each.url === PATIENTS);

    it('asks before leaving the form, and before closing the page', async () => {
      await create();
      expect(closesQuietly()).toBe(false);
      await goTo('/agenda');
      expect(question()).toContain(texts.message);
    });

    it('is not created if the user leaves while it looks for duplicates', async () => {
      const check = await create();
      await goTo('/agenda');
      check.flush([]);
      await tick();
      expect(creations()).toHaveLength(0);

      await answer(texts.leave);
      await tick();

      expect(url()).toBe('/agenda');
      expect(creations()).toHaveLength(0);
    });

    it('is created if the user decides to stay', async () => {
      const check = await create();
      await goTo('/agenda');
      check.flush([]);
      await answer(es.dialogs.cancel);
      await tick();

      expect(creations()).toHaveLength(1);
    });

    it('opens its record once created, or goes on to where the user was going', async () => {
      (await create()).flush([]);
      await tick();
      const [creation] = creations();
      await goTo('/agenda');
      expect(question()).toContain(texts.saving.title);
      creation.flush({ id: EVA.id, givenName: 'Lucía' });

      await vi.waitFor(async () => {
        await tick();
        expect(url()).toBe('/agenda');
      });
    });

    it('that fails after leaving is told without a link', async () => {
      (await create()).flush([]);
      await tick();
      const [creation] = creations();
      await goTo('/agenda');
      await answer(texts.saving.leave);
      creation.flush(null, { status: 409, statusText: 'x' });
      await tick();

      expect(TestBed.inject(PageExit).lost()).toMatchObject([
        { subject: 'create', outcome: 'refused', link: null },
      ]);
    });
  });
});
