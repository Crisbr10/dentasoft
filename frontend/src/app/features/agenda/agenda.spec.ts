import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { OverlayContainer } from '@angular/cdk/overlay';
import { WritableSignal, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { AppointmentSummary } from '../../api/models/appointment-summary';
import { Effective } from '../../api/models/effective';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { Agenda } from './agenda';
import { AgendaState } from './agenda-state';

const API = 'https://api.dentasoft.test/api/v1/clinic';

// Invented people: never real data, not even in tests (AGENTS.md).
const PRACTITIONERS = [
  { id: 'p1', displayName: 'Dra. Uno', agendaColor: '#2563EB', status: 'ACTIVE' },
  { id: 'p2', displayName: 'Dr. Dos', agendaColor: '#DB2777', status: 'ACTIVE' },
  { id: 'p3', displayName: 'Dra. Antigua', agendaColor: '#CA8A04', status: 'INACTIVE' },
];
const ROOMS = [{ id: 'g1', name: 'Gabinete 1', color: '#7C3AED', status: 'ACTIVE' }];

const ANA: AppointmentSummary = {
  id: 'cita-ana',
  patientId: 'paciente-ana',
  patient: { givenName: 'Ana', familyName: 'Prueba', deactivated: false },
  practitionerRoleId: 'p1',
  locationId: 'g1',
  startsAt: '2027-01-12T08:00:00Z',
  endsAt: '2027-01-12T08:30:00Z',
  status: 'SCHEDULED',
  visitType: 'CHECK_UP',
};
const LUIS: AppointmentSummary = {
  ...ANA,
  id: 'cita-luis',
  patientId: 'paciente-luis',
  patient: { givenName: 'Luis', familyName: 'Inventado', deactivated: false },
  practitionerRoleId: 'p2',
  // As the backend sends it, whatever the generated type says.
  locationId: null as unknown as undefined,
  status: 'CANCELLED',
};

function paged(content: unknown[], number = 0, totalPages = 1) {
  return { content, page: { number, size: 100, totalElements: content.length, totalPages } };
}

describe('Agenda', () => {
  let fixture: ComponentFixture<Agenda>;
  let http: HttpTestingController;
  let roles: WritableSignal<readonly ClinicRole[]>;
  let clinicId: WritableSignal<string | null>;
  let effective: Effective;

  beforeEach(() => {
    // 00:30 of 12 January in Madrid: still the 11th in UTC.
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-01-11T23:30:00Z') });
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    clinicId = signal<string | null>('clinic-1');
    effective = { agendaView: 'DAY', agendaColorBy: 'PRACTITIONER' };
    TestBed.configureTestingModule({
      imports: [Agenda, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: { roles, id: clinicId } },
        {
          provide: UserPreferences,
          useValue: { ensureLoaded: () => Promise.resolve(), current: () => ({ effective }) },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
    vi.useRealTimers();
  });

  const root = () => fixture.nativeElement as HTMLElement;
  const overlay = () => TestBed.inject(OverlayContainer).getContainerElement();
  const text = (element: Element | null) => element?.textContent?.replace(/\s+/g, ' ').trim();
  const columns = () => [...root().querySelectorAll('.time-grid__name')].map(text);
  const items = () =>
    [...root().querySelectorAll<HTMLElement>('[data-item]')].map((item) => item.dataset['item']);
  const summary = () => text(root().querySelector('[pageMeta]'));

  async function request(path: string): Promise<TestRequest> {
    return vi.waitFor(async () => {
      await fixture.whenStable();
      return http.expectOne((req) => req.url.startsWith(`${API}/${path}`));
    });
  }

  async function answer(appointments: unknown[] = [ANA, LUIS]): Promise<URLSearchParams> {
    const sent = await request('appointments');
    sent.flush(paged(appointments));
    await settle();
    return new URL(sent.request.urlWithParams).searchParams;
  }

  async function settle(): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('mat-spinner')).toBeNull();
    });
  }

  /** Opens the screen up to where it asks for the appointments. */
  async function open(practitioners: unknown[] = PRACTITIONERS): Promise<void> {
    fixture = TestBed.createComponent(Agenda);
    fixture.detectChanges();
    http.expectOne(`${API}`).flush({ timezone: 'Europe/Madrid' });
    (await request('practitioner-roles')).flush(paged(practitioners));
    (await request('locations')).flush(paged(ROOMS));
    await fixture.whenStable();
  }

  function press(label: string): void {
    const button = [...root().querySelectorAll('button')].find(
      (candidate) => (candidate.getAttribute('aria-label') ?? text(candidate)) === label,
    );
    button!.click();
  }

  /** Chooses in a select, found by its label, as a person does. */
  async function choose(label: string, option: string): Promise<void> {
    const field = [...root().querySelectorAll('mat-form-field')].find(
      (candidate) => text(candidate.querySelector('mat-label')) === label,
    );
    field!.querySelector<HTMLElement>('mat-select')!.click();
    await fixture.whenStable();
    const found = [...overlay().querySelectorAll<HTMLElement>('mat-option')].find(
      (candidate) => text(candidate) === option,
    );
    found!.click();
    await fixture.whenStable();
  }

  it('opens on today in the clinic, whatever day it is in UTC, with everyone', async () => {
    await open();
    const params = await answer();

    expect(params.get('from')).toBe('2027-01-11T23:00:00.000Z');
    expect(params.get('to')).toBe('2027-01-12T23:00:00.000Z');
    expect(params.get('practitionerRoleId')).toBeNull();
    expect(params.get('locationId')).toBeNull();
    expect(root().querySelectorAll('h1')).toHaveLength(1);
    expect(columns()).toEqual(['Dra. Uno', 'Dr. Dos']);
    expect(items()).toEqual(['cita-ana']);
    expect(summary()).toBe('martes, 12 de enero de 2027 · 1 cita');
  });

  it('opens with the view, the practitioner and the room of the preferences', async () => {
    effective = { agendaView: 'WEEK', defaultPractitionerId: 'p2', defaultLocationId: 'g1' };
    await open();
    const params = await answer([]);

    expect(params.get('practitionerRoleId')).toBe('p2');
    expect(params.get('locationId')).toBeNull();
    expect(params.get('from')).toBe('2027-01-10T23:00:00.000Z');
    expect(params.get('to')).toBe('2027-01-17T23:00:00.000Z');
    expect(columns()).toHaveLength(7);
    expect(root().querySelector('[role=region]')?.getAttribute('aria-label')).toMatch(
      /^Agenda de Dr\. Dos, 11/,
    );

    await choose(es.agenda.view, es.agenda.views.DAY_ROOM);
    const rooms = await answer([ANA]);
    expect(rooms.get('locationId')).toBe('g1');
    expect(rooms.get('practitionerRoleId')).toBeNull();
    expect(columns()).toEqual(['Gabinete 1']);
  });

  it('shows the week of the first practitioner when none is chosen', async () => {
    effective = { agendaView: 'WEEK' };
    await open();

    expect((await answer([])).get('practitionerRoleId')).toBe('p1');
  });

  it('asks for nothing when another view shows the same appointments', async () => {
    await open();
    await answer();
    await choose(es.agenda.view, es.agenda.views.DAY_ROOM);

    http.expectNone((req) => req.url.includes('appointments'));
    expect(columns()).toEqual(['Gabinete 1', es.agenda.noRoom]);
    expect(items()).toEqual(['cita-ana']);
  });

  it('shows only one practitioner when chosen, and everyone again', async () => {
    await open();
    await answer();
    await choose(es.agenda.practitioner, 'Dr. Dos');
    expect((await answer([LUIS])).get('practitionerRoleId')).toBe('p2');
    expect(columns()).toEqual(['Dr. Dos']);

    await choose(es.agenda.practitioner, es.agenda.allPractitioners);
    expect((await answer()).get('practitionerRoleId')).toBeNull();
  });

  it('hides the cancelled ones, says how many there are and shows them dimmed on demand', async () => {
    await open();
    await answer();
    const checkbox = root().querySelector('mat-checkbox')!;
    expect(text(checkbox)).toBe('Mostrar canceladas (1)');

    checkbox.querySelector('input')!.click();
    await fixture.whenStable();

    expect(items()).toEqual(['cita-ana', 'cita-luis']);
    expect(root().querySelector('[data-item=cita-luis]')?.className).toContain('dimmed');
    expect(summary()).toContain('2 citas');
  });

  it('goes to the next day, the previous one and today', async () => {
    await open();
    await answer();
    press(es.agenda.nextDay);
    expect((await answer([])).get('from')).toBe('2027-01-12T23:00:00.000Z');
    expect(summary()).toBe('miércoles, 13 de enero de 2027 · 0 citas');
    expect(root().querySelector<HTMLInputElement>('input')?.value).toBe('13/01/2027');

    press(es.agenda.today);
    expect((await answer()).get('from')).toBe('2027-01-11T23:00:00.000Z');
    press(es.agenda.previousDay);
    expect((await answer([])).get('from')).toBe('2027-01-10T23:00:00.000Z');
  });

  it('goes to the day typed, and stays where it is with one that does not exist', async () => {
    await open();
    await answer();
    const input = root().querySelector<HTMLInputElement>('input')!;
    const type = async (value: string) => {
      input.value = value;
      input.dispatchEvent(new Event('input'));
      input.dispatchEvent(new Event('change'));
      input.dispatchEvent(new Event('blur'));
      await fixture.whenStable();
    };

    await type('31/02/2027');
    expect(text(root().querySelector('mat-error'))).toBe(es.forms.errors.date);
    http.expectNone((req) => req.url.includes('appointments'));

    await type('28/03/2027');
    const params = await answer([]);
    // The day the clock goes forward has 23 hours.
    expect(params.get('from')).toBe('2027-03-27T23:00:00.000Z');
    expect(params.get('to')).toBe('2027-03-28T22:00:00.000Z');
  });

  it('never shows an answer that arrives late for another day', async () => {
    await open();
    const slow = await request('appointments');
    press(es.agenda.nextDay);
    const fast = await request('appointments');
    fast.flush(paged([]));
    slow.flush(paged([ANA]));
    await settle();

    expect(items()).toEqual([]);
    expect(summary()).toContain('miércoles, 13');
  });

  it('reads every page of the day', async () => {
    await open();
    (await request('appointments')).flush(paged([ANA], 0, 2));
    (await request('appointments')).flush(paged([{ ...ANA, id: 'cita-otra' }], 1, 2));
    await settle();

    expect(items()).toEqual(['cita-ana', 'cita-otra']);
  });

  it('reads the appointments again on demand', async () => {
    await open();
    await answer([]);
    press(es.agenda.refresh);
    await answer([ANA]);

    expect(items()).toEqual(['cita-ana']);
  });

  it('explains a failure without showing an empty day, and tries again', async () => {
    await open();
    (await request('appointments')).flush(null, { status: 500, statusText: 'Error' });
    await settle();
    expect(root().querySelector('app-time-grid')).toBeNull();
    expect(root().querySelector('app-tab-state [role=alert]')?.textContent).toContain(
      es.states.failed,
    );
    expect(summary()).toBe('martes, 12 de enero de 2027');

    press(es.states.retry);
    await answer();
    expect(items()).toEqual(['cita-ana']);
  });

  it('tries again when what fails are the names', async () => {
    fixture = TestBed.createComponent(Agenda);
    fixture.detectChanges();
    http.expectOne(API).flush(null, { status: 500, statusText: 'Error' });
    http.match(() => true).forEach((pending) => pending.flush(paged([])));
    await settle();
    expect(root().querySelector('app-list-toolbar')).toBeNull();

    press(es.states.retry);
    http.expectOne(API).flush({ timezone: 'Atlantic/Canary' });
    (await request('practitioner-roles')).flush(paged(PRACTITIONERS));
    (await request('locations')).flush(paged(ROOMS));
    // 23:30 of the 11th in the Canary Islands.
    expect((await answer([])).get('from')).toBe('2027-01-11T00:00:00.000Z');
  });

  it('says so when there is no practitioner yet, and still shows the rooms', async () => {
    await open([]);
    await answer([]);
    expect(root().textContent).toContain(es.agenda.noPractitioners);

    await choose(es.agenda.view, es.agenda.views.DAY_ROOM);
    expect(columns()).toEqual(['Gabinete 1', es.agenda.noRoom]);

    await choose(es.agenda.view, es.agenda.views.WEEK);
    expect(root().textContent).toContain(es.agenda.noPractitioners);
  });

  it('leads whoever can add the first practitioner there, and tells the others whom to ask', async () => {
    roles.set(['RECEPCION']);
    await open([]);
    await answer([]);
    const link = () => root().querySelector('app-no-practitioners a');
    expect(link()).toBeNull();
    expect(root().textContent).toContain(es.practitioners.none.ask);

    roles.set(['ADMIN_CLINICA']);
    await fixture.whenStable();
    expect(text(link())).toBe(es.practitioners.none.add);
    expect(link()?.getAttribute('href')).toBe('/configuracion/profesionales');
    expect(root().textContent).not.toContain(es.practitioners.none.ask);
  });

  it('comes back to the day it was left on, but only in the same clinic', async () => {
    await open();
    await answer();
    press(es.agenda.nextDay);
    await answer();
    fixture.destroy();

    await open();
    expect((await answer([])).get('from')).toBe('2027-01-12T23:00:00.000Z');
    fixture.destroy();

    clinicId.set('clinic-2');
    await open();
    expect((await answer([])).get('from')).toBe('2027-01-11T23:00:00.000Z');
  });

  describe('opening an appointment', () => {
    async function dialogOf(appointment: AppointmentSummary): Promise<HTMLElement> {
      await open();
      await answer([appointment]);
      root().querySelector<HTMLElement>('[data-item]')!.click();
      await fixture.whenStable();
      return overlay().querySelector('mat-dialog-container')!;
    }

    it('shows it without reading anything else, with the way to the record', async () => {
      const dialog = await dialogOf(ANA);

      expect(text(dialog.querySelector('h2'))).toBe('Prueba, Ana');
      const details = text(dialog.querySelector('dl'));
      for (const part of ['09:00 – 09:30', 'Dra. Uno', 'Gabinete 1', 'Programada', 'Revisión']) {
        expect(details).toContain(part);
      }
      expect(text(dialog)).not.toContain(es.agenda.specialCase);
      expect(dialog.querySelector('a')?.getAttribute('href')).toBe('/pacientes/paciente-ana');
    });

    it('says which of the two 02:30 of October it is', async () => {
      const dialog = await dialogOf({
        ...ANA,
        startsAt: '2027-10-31T00:30:00Z',
        endsAt: '2027-10-31T01:30:00Z',
      });

      expect(text(dialog.querySelector('dl'))).toContain('02:30 (1.ª) – 02:30 (2.ª)');
    });

    it('does not lead to the record of a deactivated patient who cannot be seen', async () => {
      const dialog = await dialogOf({ ...ANA, patient: { deactivated: true } });

      expect(text(dialog.querySelector('h2'))).toBe(es.agenda.patientDeactivated);
      expect(dialog.querySelector('a')).toBeNull();
    });

    it('does for an administrator, and says that they are deactivated', async () => {
      roles.set(['ADMIN_CLINICA']);
      const dialog = await dialogOf({ ...ANA, patient: { ...ANA.patient, deactivated: true } });

      expect(text(dialog.querySelector('dl'))).toContain(es.patients.status.DEACTIVATED);
      expect(dialog.querySelector('a')).not.toBeNull();
    });
  });

  describe('opened from a link to a day', () => {
    const at = (dia: string) => {
      TestBed.inject(ActivatedRoute).snapshot.queryParams = { dia };
      return vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    };

    it('shows everyone that day whatever was chosen, and leaves the address', async () => {
      effective = { agendaView: 'WEEK', defaultPractitionerId: 'p-1' };
      const navigate = at('2027-03-28');
      await open();
      const params = await answer([]);

      expect(params.get('from')).toBe('2027-03-27T23:00:00.000Z');
      expect(params.get('to')).toBe('2027-03-28T22:00:00.000Z');
      expect(params.has('practitionerRoleId')).toBe(false);
      expect(navigate).toHaveBeenCalledWith(
        [],
        expect.objectContaining({ queryParams: { dia: null }, replaceUrl: true }),
      );
    });

    it('opens as usual if it is not a day', async () => {
      at('2027-02-30');
      await open();
      expect((await answer([])).get('from')).toBe('2027-01-11T23:00:00.000Z');
    });
  });

  describe('after giving an appointment', () => {
    const announce = (outcome: 'given' | 'already') =>
      TestBed.inject(AgendaState).announce({
        outcome,
        date: '2027-01-20',
        practitionerId: 'p2',
        roomId: null,
      });

    it('opens on its day with no filter that hides it, and says it only there', async () => {
      effective = { agendaView: 'DAY', defaultPractitionerId: 'p1' };
      announce('given');
      await open();
      const params = await answer([]);
      expect(params.get('from')).toBe('2027-01-19T23:00:00.000Z');
      expect(params.has('practitionerRoleId')).toBe(false);
      expect(text(root().querySelector('app-alert'))).toBe('Cita dada.');

      press('Día siguiente');
      await answer([]);
      expect(text(root().querySelector('app-alert'))).toBe('');
    });

    it('opens the week of its practitioner', async () => {
      effective = { agendaView: 'WEEK', defaultPractitionerId: 'p1' };
      announce('already');
      await open();
      expect((await answer([])).get('practitionerRoleId')).toBe('p2');
      expect(text(root().querySelector('app-alert'))).toBe('La cita ya estaba dada.');
    });

    it('says it once', async () => {
      announce('given');
      await open();
      await answer([]);
      fixture.destroy();
      await open();
      await answer([]);
      expect(text(root().querySelector('app-alert'))).toBe('');
    });
  });

  it('offers to give an appointment only if there is somebody to give it with', async () => {
    const link = () => root().querySelector('a[href="/agenda/nueva"]');
    await open();
    await answer([]);
    expect(text(link())).toBe('Dar cita');

    fixture.destroy();
    await open(PRACTITIONERS.filter(({ status }) => status === 'INACTIVE'));
    await fixture.whenStable();
    expect(link()).toBeNull();
  });

  describe('moving an appointment', () => {
    const RULES = {
      open: [{ dayOfWeek: 'TUESDAY', openingTime: '09:00:00', closingTime: '20:00:00' }],
      working: (practitionerRoleId: string) => [
        {
          practitionerRoleId,
          dayOfWeek: 'TUESDAY',
          startTime: '09:00:00',
          endTime: '20:00:00',
          validFrom: '2027-01-01',
          validTo: null,
        },
      ],
    };
    const problem = (code: string, title: string, detail: string) => ({
      type: `urn:dentasoft:problem:${code}`,
      title,
      detail,
    });
    const PRACTITIONER_BUSY = problem(
      'appointment-practitioner-busy',
      'Franja ocupada',
      'El profesional ya tiene una cita en esa franja.',
    );
    const ROOM_BUSY = problem(
      'appointment-room-busy',
      'Gabinete ocupado',
      'El gabinete ya está ocupado en esa franja.',
    );
    const conflict = { status: 409, statusText: 'Conflict' };
    const item = () => root().querySelector<HTMLElement>('[data-item=cita-ana]')!;
    const column = () =>
      text(
        item().closest('ul')!.getAttribute('aria-labelledby') === null
          ? null
          : document.getElementById(item().closest('ul')!.getAttribute('aria-labelledby')!),
      );
    const alert = () => text(root().querySelector('app-alert [role=alert]'));
    const status = () => text(root().querySelector('app-alert [role=status]'));
    const dialog = () => overlay().querySelector('mat-dialog-container');

    beforeEach(() => {
      Element.prototype.scrollIntoView = vi.fn();
    });

    afterEach(() => {
      fixture.nativeElement.remove();
      Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
    });

    async function show(appointments: unknown[] = [{ ...ANA, version: 3 }]): Promise<void> {
      await open();
      document.body.append(fixture.nativeElement);
      await answer(appointments);
    }

    async function keys(...names: string[]): Promise<void> {
      for (const key of names) {
        document.activeElement!.dispatchEvent(
          new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }),
        );
        await fixture.whenStable();
      }
    }

    /** With the keyboard: half an hour later, and with the practitioner beside. */
    async function moveBeside(): Promise<void> {
      item().focus();
      await keys(' ', ...Array<string>(6).fill('ArrowDown'), 'ArrowRight', 'Enter');
    }

    async function rules(practitioner = 'p2', blocks: unknown[] = []): Promise<void> {
      (await request('agenda-blocks')).flush(blocks);
      (await request('hours-of-operation')).flush(RULES.open);
      const asked = await request('practitioner-schedules');
      expect(new URL(asked.request.urlWithParams).searchParams.get('practitionerRoleId')).toBe(
        practitioner,
      );
      asked.flush(RULES.working(practitioner));
      await fixture.whenStable();
    }

    async function sent(): Promise<TestRequest> {
      const move = await request('appointments/cita-ana/move');
      expect(move.request.method).toBe('POST');
      return move;
    }

    async function done(): Promise<void> {
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(alert() || status()).not.toBe('');
      });
    }

    /** The dialog once it says `expected`: its container is there before its content. */
    async function asked(expected: string): Promise<Element> {
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(text(dialog())).toContain(expected);
      });
      return dialog()!;
    }

    function click(label: string, within: Element = root()): void {
      const button = [...within.querySelectorAll('button')].find(
        (candidate) => text(candidate) === label,
      );
      expect(button, label).toBeDefined();
      button!.click();
    }

    const saved = (body: object) => ({ ...ANA, ...body, version: 4, specialCase: null });

    it('is drawn there at once, saved with its version, and keeps the focus', async () => {
      await show();
      await moveBeside();
      expect(column()).toBe('Dr. Dos');
      expect(text(item())).toContain('Sin guardar');

      await rules();
      const move = await sent();
      expect(move.request.body).toEqual({
        practitionerRoleId: 'p2',
        locationId: 'g1',
        startsAt: '2027-01-12T08:30:00.000Z',
        endsAt: '2027-01-12T09:00:00.000Z',
        version: 3,
      });
      move.flush(saved(move.request.body as object));
      await done();

      // Without another audited read of the list: http.verify.
      expect(status()).toBe('Cita movida: martes, 12 de enero de 2027, a las 09:30.');
      expect(column()).toBe('Dr. Dos');
      expect(text(item())).not.toContain('Sin guardar');
      expect(document.activeElement).toBe(item());

      // The next move carries the new version.
      await keys(' ', 'ArrowDown', 'Enter');
      await rules();
      const next = await sent();
      expect(next.request.body).toMatchObject({ version: 4 });
      next.flush(saved(next.request.body as object));
      await done();
    });

    it('sends nothing when Escape cancels it', async () => {
      await show();
      item().focus();
      await keys(' ', 'ArrowDown', 'Escape');
      expect(text(item())).toContain('09:00');
      expect(text(item())).not.toContain('Sin guardar');
    });

    it('asks before leaving it in the past, and puts it back if the user does not go on', async () => {
      vi.setSystemTime(new Date('2027-01-12T12:00:00Z'));
      await show();
      await moveBeside();
      await rules();
      const question = await asked('No moverla');
      expect(text(question.querySelector('ul'))).toBe(es.agenda.warnings.past);
      expect(text(question)).toContain('¿Quieres mover la cita de todas formas?');

      click('No moverla', question);
      await done();
      expect(column()).toBe('Dra. Uno');
      expect(status()).toBe('La cita sigue donde estaba.');
      await vi.waitFor(() => expect(document.activeElement).toBe(item()));

      await moveBeside();
      await rules();
      click('Mover igualmente', await asked('Mover igualmente'));
      const move = await sent();
      move.flush(saved(move.request.body as object));
      await done();
      expect(column()).toBe('Dr. Dos');
    });

    it('asks once with every warning: past and a block', async () => {
      vi.setSystemTime(new Date('2027-01-12T12:00:00Z'));
      await show();
      await moveBeside();
      await rules('p2', [
        {
          scope: 'CLINIC',
          reason: 'HOLIDAY',
          startsAt: '2027-01-11T23:00:00Z',
          endsAt: '2027-01-12T23:00:00Z',
        },
      ]);
      const question = await asked('No moverla');
      expect(question.querySelectorAll('li')).toHaveLength(2);
      click('No moverla', question);
      await done();
    });

    it('stays where it was left when the room is busy, until it is put back', async () => {
      await show();
      await moveBeside();
      await rules();
      (await sent()).flush(ROOM_BUSY, conflict);
      await done();

      expect(alert()).toContain('Gabinete ocupado');
      expect(alert()).toContain('La cita no se ha movido.');
      expect(dialog()).toBeNull();
      expect(column()).toBe('Dr. Dos');
      expect(text(item())).toContain('Sin guardar');

      click(es.agenda.move.leave);
      await fixture.whenStable();
      expect(column()).toBe('Dra. Uno');
      expect(alert()).toBe('');
      expect(status()).toBe('La cita sigue donde estaba.');
    });

    it('opens the form where it was refused, to choose another place', async () => {
      await show();
      await moveBeside();
      await rules();
      (await sent()).flush(ROOM_BUSY, conflict);
      await done();
      click(es.agenda.move.another);
      const form = await asked('Cancelar');
      expect(form.querySelector<HTMLInputElement>('[formcontrolname=time]')!.value).toBe('09:30');
      expect(text(form.querySelector('[formcontrolname=practitionerRoleId]'))).toBe('Dr. Dos');
      click('Cancelar', form);
      await vi.waitFor(() => expect(dialog()).toBeNull());
      expect(column()).toBe('Dr. Dos');
    });

    it('offers a special case when the practitioner is busy, with its reason', async () => {
      await show();
      await moveBeside();
      await rules();
      (await sent()).flush(PRACTITIONER_BUSY, conflict);
      const question = await asked('Mover igualmente como caso especial');
      const reason = question.querySelector('textarea')!;
      reason.value = ' Urgencia ';
      reason.dispatchEvent(new Event('input', { bubbles: true }));
      click('Mover igualmente como caso especial', question);

      const move = await sent();
      expect(move.request.body).toMatchObject({ specialCase: { reason: 'Urgencia' } });
      move.flush({ ...saved(move.request.body as object), specialCase: { reason: 'Urgencia' } });
      await done();
      expect(text(item())).toContain('Caso especial');
    });

    it('keeps it in sight with the error when no special case is wanted', async () => {
      await show();
      await moveBeside();
      await rules();
      (await sent()).flush(PRACTITIONER_BUSY, conflict);
      click('Elegir otra hora', await asked('Elegir otra hora'));
      await done();
      expect(alert()).toContain('Franja ocupada');
      expect(column()).toBe('Dr. Dos');
    });

    it('sends nothing when the schedules cannot be read', async () => {
      await show();
      await moveBeside();
      (await request('agenda-blocks')).error(new ProgressEvent('error'));
      http.expectOne(`${API}/hours-of-operation`);
      http.expectOne((req) => req.url === `${API}/practitioner-schedules`);
      await done();
      expect(alert()).toBe(es.agenda.move.unchecked);
      expect(text(item())).toContain('Sin guardar');
    });

    it('reads the agenda again when someone else changed it, or the answer is lost', async () => {
      await show();
      await moveBeside();
      await rules();
      (await sent()).flush(problem('version-conflict', 'Datos modificados', '…'), conflict);
      await answer([
        { ...ANA, version: 9, startsAt: '2027-01-12T10:00:00Z', endsAt: '2027-01-12T10:30:00Z' },
      ]);
      expect(alert()).toBe(es.agenda.move.changed);
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(text(item())).toContain('11:00');
      });
      expect(column()).toBe('Dra. Uno');

      item().focus();
      await keys(' ', 'ArrowDown', 'Enter');
      await rules('p1');
      const move = await sent();
      expect(move.request.body).toMatchObject({ version: 9 });
      move.error(new ProgressEvent('error'));
      await answer([{ ...ANA, version: 10 }]);
      expect(alert()).toBe(es.agenda.move.unsure);
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(text(item())).toContain('09:00');
      });
    });

    it('does not move one that is over', async () => {
      await show([{ ...ANA, status: 'FULFILLED' }]);
      item().focus();
      await keys(' ', 'ArrowDown', 'Enter');
      expect(text(item())).not.toContain('Sin guardar');

      item().click();
      expect(text(await asked('Prueba, Ana'))).not.toContain(es.agenda.move.action);
    });

    it('gives it no room when it is left in «Sin gabinete»', async () => {
      effective = { agendaView: 'DAY_ROOM' };
      await show();
      item().focus();
      await keys(' ', 'ArrowRight', 'Enter');
      await rules('p1');
      const move = await sent();
      expect(move.request.body).not.toHaveProperty('locationId');
      move.flush({ ...saved(move.request.body as object), locationId: null });
      await done();
      expect(column()).toBe('Sin gabinete');
    });

    it('moves it to the right hour of another day when the clock goes forward', async () => {
      // From Saturday 27 to Sunday 28 March 2027, at 10:00 of the clinic both days.
      effective = { agendaView: 'WEEK', defaultPractitionerId: 'p1' };
      vi.setSystemTime(new Date('2027-03-25T08:00:00Z'));
      await show([
        { ...ANA, startsAt: '2027-03-27T09:00:00Z', endsAt: '2027-03-27T09:30:00Z', version: 0 },
      ]);
      item().focus();
      await keys(' ', 'ArrowRight', 'Enter');
      (await request('agenda-blocks')).flush([]);
      (await request('hours-of-operation')).flush([]);
      (await request('practitioner-schedules')).flush([]);
      click('Mover igualmente', await asked('Mover igualmente'));
      const move = await sent();
      expect(move.request.body).toMatchObject({
        startsAt: '2027-03-28T08:00:00.000Z',
        endsAt: '2027-03-28T08:30:00.000Z',
      });
      move.flush(saved(move.request.body as object));
      await done();
      expect(text(item())).toContain('10:00');
    });

    describe('with the form', () => {
      const field = (name: string) =>
        dialog()!.querySelector<HTMLInputElement>(`[formcontrolname=${name}]`)!;

      async function openForm(): Promise<void> {
        item().click();
        click(es.agenda.move.action, await asked(es.agenda.move.action));
        await vi.waitFor(async () => {
          await fixture.whenStable();
          expect(dialog()?.querySelector('form')).toBeTruthy();
        });
      }

      function write(name: string, value: string): void {
        field(name).value = value;
        field(name).dispatchEvent(new Event('input', { bubbles: true }));
        field(name).dispatchEvent(new Event('blur'));
      }

      it('moves it to a day out of sight, and goes there', async () => {
        effective = { agendaView: 'DAY', defaultPractitionerId: 'p1' };
        await show();
        await openForm();
        expect(field('day').value).toBe('12/01/2027');
        expect(field('time').value).toBe('09:00');
        write('day', '19/01/2027');
        write('time', '16:00');
        await fixture.whenStable();
        expect(text(dialog())).toContain('Termina a las 16:30.');
        click('Mover cita', dialog()!);
        await rules('p1');
        const move = await sent();
        expect(move.request.body).toEqual({
          practitionerRoleId: 'p1',
          locationId: 'g1',
          startsAt: '2027-01-19T15:00:00.000Z',
          endsAt: '2027-01-19T15:30:00.000Z',
          version: 3,
        });
        const moved = saved(move.request.body as object);
        move.flush(moved);
        const read = await answer([moved]);
        expect(read.get('from')).toBe('2027-01-18T23:00:00.000Z');
        expect(read.get('practitionerRoleId')).toBe('p1');
        expect(status()).toBe('Cita movida: martes, 19 de enero de 2027, a las 16:00.');
        await vi.waitFor(() => expect(document.activeElement).toBe(item()));
      });

      it('stays open when the place is refused', async () => {
        await show();
        await openForm();
        write('time', '10:00');
        click('Mover cita', dialog()!);
        await rules('p1');
        (await sent()).flush(ROOM_BUSY, conflict);
        await vi.waitFor(async () => {
          await fixture.whenStable();
          expect(text(dialog())).toContain('Gabinete ocupado');
        });
        click('Cancelar', dialog()!);
        await vi.waitFor(() => expect(dialog()).toBeNull());
        expect(text(item())).toContain('09:00');
      });

      it('sends nothing if nothing changes, nor for an hour that does not exist', async () => {
        await show();
        await openForm();
        write('day', '28/03/2027');
        write('time', '02:30');
        await fixture.whenStable();
        click('Mover cita', dialog()!);
        await fixture.whenStable();
        expect(text(dialog())).toContain(es.agenda.give.skippedHour);

        write('day', '12/01/2027');
        write('time', '09:00');
        click('Mover cita', dialog()!);
        await done();
        expect(status()).toBe('La cita sigue donde estaba.');
      });

      it('keeps the second pass of the hour October repeats, and says when it is the first', async () => {
        vi.setSystemTime(new Date('2027-10-30T22:30:00Z'));
        const night = { startsAt: '2027-10-31T01:30:00Z', endsAt: '2027-10-31T02:00:00Z' };
        await show([{ ...ANA, ...night, version: 3 }]);
        await openForm();
        expect(field('time').value).toBe('02:30');
        expect(text(dialog())).not.toContain('El reloj repite esa hora');
        write('time', '02:15');
        await fixture.whenStable();
        expect(text(dialog())).toContain('El reloj repite esa hora');
        write('time', '02:30');
        field('locationId').click();
        await fixture.whenStable();
        [...overlay().querySelectorAll<HTMLElement>('mat-option')]
          .find((option) => text(option) === es.agenda.noRoom)!
          .click();
        click('Mover cita', dialog()!);
        (await request('agenda-blocks')).flush([]);
        (await request('hours-of-operation')).flush([]);
        (await request('practitioner-schedules')).flush([]);
        await vi.waitFor(() => expect(overlay().textContent).toContain('Mover igualmente'));
        click('Mover igualmente', overlay());
        const move = await sent();
        expect(move.request.body).toMatchObject({ startsAt: '2027-10-31T01:30:00.000Z' });
        move.flush({ ...saved(move.request.body as object), locationId: null });
        await done();
      });
    });
  });
});
