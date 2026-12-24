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
import { provideDates } from '../../shared/forms/dates';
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
        provideDates(),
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
    expect(root().querySelector('[role=alert]')?.textContent).toContain(es.states.failed);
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
      const dialog = await dialogOf({ ...ANA, specialCase: true });

      expect(text(dialog.querySelector('h2'))).toBe('Prueba, Ana');
      const details = text(dialog.querySelector('dl'));
      for (const part of ['09:00 – 09:30', 'Dra. Uno', 'Gabinete 1', 'Programada', 'Revisión']) {
        expect(details).toContain(part);
      }
      expect(details).toContain(es.agenda.specialCaseHelp);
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
});
