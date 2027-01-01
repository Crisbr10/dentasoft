import { OverlayContainer } from '@angular/cdk/overlay';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { AppointmentRequest } from '../../api/models/appointment-request';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { AgendaState } from './agenda-state';
import { AppointmentCreate } from './appointment-create';

const API = 'https://api.dentasoft.test/api/v1/clinic';

// Invented people: never real data, not even in tests (AGENTS.md).
const ANA = { id: 'paciente-ana', recordNumber: 12, givenName: 'Ana', familyName: 'Prueba' };
const PRACTITIONERS = [
  { id: 'p1', displayName: 'Dra. Uno', status: 'ACTIVE' },
  { id: 'p2', displayName: 'Dr. Dos', status: 'ACTIVE' },
];
const ROOMS = [{ id: 'g1', name: 'Gabinete 1', status: 'ACTIVE' }];

// 12 January 2027 is a Tuesday; Madrid is one hour ahead of UTC.
const OPEN = [{ dayOfWeek: 'TUESDAY', openingTime: '09:00:00', closingTime: '20:00:00' }];
const WORKING = [
  {
    practitionerRoleId: 'p1',
    dayOfWeek: 'TUESDAY',
    startTime: '09:00:00',
    endTime: '14:00:00',
    validFrom: '2027-01-01',
    validTo: null,
  },
];
const HOLIDAY = {
  scope: 'CLINIC',
  reason: 'HOLIDAY',
  startsAt: '2027-01-11T23:00:00Z',
  endsAt: '2027-01-12T23:00:00Z',
};
const GIVEN = {
  id: 'cita',
  practitionerRoleId: 'p1',
  locationId: null,
  startsAt: '2027-01-12T08:30:00Z',
  endsAt: '2027-01-12T09:00:00Z',
};
const BUSY = {
  type: 'urn:dentasoft:problem:appointment-practitioner-busy',
  title: 'Franja ocupada',
  detail: 'El profesional ya tiene una cita en esa franja.',
};
const ROOM_BUSY = {
  type: 'urn:dentasoft:problem:appointment-room-busy',
  title: 'Gabinete ocupado',
  detail: 'El gabinete ya está ocupado en esa franja.',
};

const paged = (content: unknown[], totalElements = content.length) => ({
  content,
  page: { number: 0, size: 100, totalElements, totalPages: 1 },
});

describe('AppointmentCreate', () => {
  let fixture: ComponentFixture<AppointmentCreate>;
  let http: HttpTestingController;
  let navigate: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    vi.useFakeTimers({
      toFake: ['Date', 'setInterval', 'clearInterval'],
      now: new Date('2027-01-11T23:30:00Z'),
    });
    TestBed.configureTestingModule({
      imports: [AppointmentCreate, translocoTesting(), MatIconTestingModule],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: { id: signal('clinic-1') } },
        {
          provide: UserPreferences,
          useValue: {
            ensureLoaded: () => Promise.resolve(),
            current: () => ({ effective: { defaultPractitionerId: 'p1' } }),
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  const root = () => fixture.nativeElement as HTMLElement;
  const overlay = () => TestBed.inject(OverlayContainer).getContainerElement();
  const text = (element: Element | null | undefined) =>
    element?.textContent?.replace(/\s+/g, ' ').trim() ?? '';
  const field = (name: string) =>
    root().querySelector<HTMLInputElement>(`[formcontrolname="${name}"]`)!;
  const dialog = () => overlay().querySelector('mat-dialog-container');
  const state = () => TestBed.inject(AgendaState);

  async function request(path: string): Promise<TestRequest> {
    return vi.waitFor(async () => {
      await fixture.whenStable();
      return http.expectOne((req) => req.url === `${API}/${path}`);
    });
  }

  async function open(): Promise<void> {
    fixture = TestBed.createComponent(AppointmentCreate);
    fixture.detectChanges();
    http.expectOne(API).flush({ timezone: 'Europe/Madrid' });
    http.expectOne(`${API}/settings`).flush({ defaultAppointmentMinutes: 30 });
    (await request('practitioner-roles')).flush(paged(PRACTITIONERS));
    (await request('locations')).flush(paged(ROOMS));
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(field('time')).not.toBeNull();
    });
  }

  function write(input: HTMLInputElement, value: string): void {
    input.value = value;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dispatchEvent(new Event('blur'));
  }

  function press(label: string, within: Element = root()): void {
    const button = [...within.querySelectorAll('button')].find(
      (candidate) => text(candidate) === label,
    );
    expect(button, label).toBeDefined();
    button!.click();
  }

  async function choose(name: string, option: string): Promise<void> {
    field(name).click();
    await fixture.whenStable();
    [...overlay().querySelectorAll<HTMLElement>('mat-option')]
      .find((candidate) => text(candidate) === option)!
      .click();
    await fixture.whenStable();
  }

  async function choosePatient(typed = 'Ana', body: object = { name: 'Ana' }): Promise<void> {
    const input = field('patient').querySelector('input')!;
    input.focus();
    input.value = typed;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await vi.advanceTimersByTimeAsync(300);
    const search = await request('patients/search');
    expect(search.request.body).toEqual(body);
    search.flush(paged([ANA]));
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(overlay().querySelector('mat-option')).not.toBeNull();
    });
    expect(text(overlay().querySelector('mat-option'))).toBe('Prueba, Ana Historia n.º 12');
    overlay().querySelector<HTMLElement>('mat-option')!.click();
    await fixture.whenStable();
  }

  /** Everything but the practitioner, the day and the duration, which come filled in. */
  async function fill(time = '09:30'): Promise<void> {
    await open();
    await choosePatient();
    await choose('visitType', 'Revisión');
    write(field('time'), time);
    await fixture.whenStable();
  }

  async function rules(blocks: unknown[] = [], working: unknown[] = WORKING): Promise<void> {
    const asked = await request('agenda-blocks');
    asked.flush(blocks);
    (await request('hours-of-operation')).flush(OPEN);
    (await request('practitioner-schedules')).flush(working);
    await fixture.whenStable();
  }

  async function sent(): Promise<{ req: TestRequest; key: string; body: AppointmentRequest }> {
    const req = await request('appointments');
    expect(req.request.method).toBe('POST');
    return {
      req,
      key: req.request.headers.get('Idempotency-Key')!,
      body: req.request.body as AppointmentRequest,
    };
  }

  /** The dialog once it says `expected`: its container is there before its content. */
  async function asked(...expected: string[]): Promise<Element> {
    await vi.waitFor(() => {
      for (const each of expected) {
        expect(text(dialog())).toContain(each);
      }
    });
    return dialog()!;
  }

  async function settled(): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector<HTMLButtonElement>('[type=submit]')!.disabled).toBe(false);
    });
  }

  it('gives the appointment at the time of the clinic, and goes to its day', async () => {
    await fill();
    expect(text(root())).toContain('Termina a las 10:00.');
    write(field('reason'), '  Le molesta una muela  ');
    press('Dar cita');
    await rules();

    const { req, key, body } = await sent();
    expect(key).toMatch(/^[0-9a-f-]{36}$/);
    expect(body).toEqual({
      patientId: 'paciente-ana',
      practitionerRoleId: 'p1',
      startsAt: '2027-01-12T08:30:00.000Z',
      endsAt: '2027-01-12T09:00:00.000Z',
      visitType: 'CHECK_UP',
      reason: 'Le molesta una muela',
    });
    req.flush(GIVEN, { status: 201, statusText: 'Created' });
    await settled();

    // Nothing of the patient in the address.
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/agenda']);
    expect(state().takeGiven()).toEqual({
      outcome: 'given',
      date: '2027-01-12',
      practitionerId: 'p1',
      roomId: null,
    });
  });

  it('opens on what the agenda shows, but never on a past day', async () => {
    const last = { view: 'DAY', practitionerId: 'p2', roomId: 'g1', showCancelled: false } as const;
    state().save({ ...last, date: '2027-01-20' });
    await open();
    expect(field('day').value).toBe('20/01/2027');
    expect(text(field('practitionerRoleId'))).toBe('Dr. Dos');
    expect(text(field('locationId'))).toBe('Gabinete 1');

    state().save({ ...last, date: '2027-01-04' });
    await open();
    expect(field('day').value).toBe('12/01/2027');
  });

  it('sends nothing until every field is right, and goes to the first wrong one', async () => {
    await open();
    write(field('patient').querySelector('input')!, 'An');
    press('Dar cita');
    await fixture.whenStable();

    expect(text(root())).toContain('Elige un paciente de la lista.');
    expect(document.activeElement).toBe(field('patient').querySelector('input'));
  });

  it('finds the patient by record number too, and forgets them if the text changes', async () => {
    await open();
    await choosePatient('12', { recordNumber: 12 });
    const input = field('patient').querySelector('input')!;
    expect(input.value).toBe('Prueba, Ana');

    write(input, '');
    press('Dar cita');
    await fixture.whenStable();
    expect(text(field('patient'))).toContain('Este campo es obligatorio.');
  });

  it('refuses an hour the clock skips', async () => {
    await fill('02:30');
    write(field('day'), '28/03/2027');
    await fixture.whenStable();
    expect(text(root())).toContain('Esa hora no existe ese día');

    press('Dar cita');
    await fixture.whenStable();
    // http.verify: no request was made.
  });

  it('asks before giving it outside the hours or on a block, and once', async () => {
    await fill('15:00');
    press('Dar cita');
    await rules([HOLIDAY]);
    const question = await asked(
      'El profesional no trabaja a esa hora',
      'La clínica tiene un bloqueo a esa hora (Festivo).',
      'Volver a la cita',
    );
    expect(text(question)).not.toContain('La clínica está cerrada');

    press('Volver a la cita', question);
    await settled();
    expect(navigate).not.toHaveBeenCalled();

    press('Dar cita');
    await rules([HOLIDAY]);
    press('Dar cita igualmente', await asked('Dar cita igualmente'));
    (await sent()).req.error(new ProgressEvent('error'));
    await settled();

    // The same appointment and the same warnings: already accepted.
    press('Dar cita');
    await rules([HOLIDAY]);
    (await sent()).req.flush(GIVEN, { status: 201, statusText: 'Created' });
    await settled();
  });

  it('asks before giving it in the past, and gives it if the user goes on', async () => {
    vi.setSystemTime(new Date('2027-01-12T10:00:00Z'));
    await fill('09:30');
    press('Dar cita');
    await rules();
    const past = 'La cita queda en el pasado: esa hora ya ha pasado.';
    const question = await asked(past, 'Dar cita igualmente');
    expect(text(question.querySelector('ul'))).toBe(past);

    press('Dar cita igualmente', question);
    (await sent()).req.flush(GIVEN, { status: 201, statusText: 'Created' });
    await settled();
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/agenda']);
  });

  it('sends nothing when the schedules cannot be read', async () => {
    await fill();
    press('Dar cita');
    (await request('agenda-blocks')).error(new ProgressEvent('error'));
    http.expectOne(`${API}/hours-of-operation`);
    http.expectOne((req) => req.url === `${API}/practitioner-schedules`);
    await settled();
    expect(text(root())).toContain('No se ha podido comprobar el horario');
  });

  it('repeats the key when the answer was lost, and says it was already given', async () => {
    await fill();
    press('Dar cita');
    await rules();
    const first = await sent();
    first.req.error(new ProgressEvent('error'));
    await settled();
    expect(text(root())).toContain('no se dará dos veces');

    press('Dar cita');
    await rules();
    const second = await sent();
    expect(second.key).toBe(first.key);
    expect(second.body).toEqual(first.body);
    second.req.flush(
      // Someone moved it meanwhile: the agenda opens where it is now.
      { ...GIVEN, startsAt: '2027-01-13T08:30:00Z', endsAt: '2027-01-13T09:00:00Z' },
      { status: 201, statusText: 'Created', headers: { 'Idempotent-Replayed': 'true' } },
    );
    await settled();
    expect(state().takeGiven()).toMatchObject({ outcome: 'already', date: '2027-01-13' });
  });

  it('takes another key when something changes after an error', async () => {
    await fill();
    press('Dar cita');
    await rules();
    const first = await sent();
    first.req.error(new ProgressEvent('error'));
    await settled();

    write(field('notes'), 'Prefiere por la mañana');
    press('Dar cita');
    await rules();
    const second = await sent();
    expect(second.key).not.toBe(first.key);
    second.req.flush(GIVEN, { status: 201, statusText: 'Created' });
    await settled();
  });

  it('offers a special case when the practitioner is busy, always with a reason', async () => {
    await fill();
    press('Dar cita');
    await rules();
    const first = await sent();
    first.req.flush(BUSY, { status: 409, statusText: 'Conflict' });
    await asked('Dar igualmente como caso especial');

    press('Dar igualmente como caso especial', dialog()!);
    await fixture.whenStable();
    expect(text(dialog())).toContain('Este campo es obligatorio.');
    const reason = dialog()!.querySelector('textarea')!;
    reason.value = 'Urgencia ';
    reason.dispatchEvent(new Event('input', { bubbles: true }));
    press('Dar igualmente como caso especial', dialog()!);

    const second = await sent();
    expect(second.key).not.toBe(first.key);
    expect(second.body).toEqual({ ...first.body, specialCase: { reason: 'Urgencia' } });
    second.req.error(new ProgressEvent('error'));
    await settled();

    // Trying again is the same special case: without its reason it would be given twice.
    press('Dar cita');
    await rules();
    const third = await sent();
    expect(third.key).toBe(second.key);
    expect(third.body).toEqual(second.body);
    third.req.flush(GIVEN, { status: 201, statusText: 'Created' });
    await settled();
  });

  it('says the practitioner is busy when no special case is wanted', async () => {
    await fill();
    press('Dar cita');
    await rules();
    (await sent()).req.flush(BUSY, { status: 409, statusText: 'Conflict' });
    press('Volver a la cita', await asked('Volver a la cita'));
    await settled();
    expect(text(root())).toContain('Franja ocupada');
  });

  it('offers no special case for a busy room', async () => {
    await fill();
    await choose('locationId', 'Gabinete 1');
    press('Dar cita');
    await rules();
    const { req, body } = await sent();
    expect(body.locationId).toBe('g1');
    req.flush(ROOM_BUSY, { status: 409, statusText: 'Conflict' });
    await settled();
    expect(dialog()).toBeNull();
    expect(text(root())).toContain('Gabinete ocupado');
  });

  describe('search of free slots', () => {
    const slot = (startsAt: string, practitionerRoleId = 'p1') => ({
      startsAt,
      endsAt: startsAt,
      practitionerRoleId,
      locationId: null,
    });
    const options = () => [...root().querySelectorAll<HTMLElement>('[data-slot]')];

    async function found(slots: unknown[], total = slots.length): Promise<URLSearchParams> {
      const req = await request('available-slots');
      req.flush(paged(slots, total));
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(text(root())).not.toContain('Buscando huecos…');
      });
      return new URL(req.request.urlWithParams).searchParams;
    }

    it('searches with what the form says, and fills it with the slot chosen', async () => {
      await open();
      press('Buscar huecos');
      const asked = await found([
        slot('2027-01-12T09:30:00+01:00'),
        slot('2027-01-13T10:00:00+01:00'),
      ]);
      expect(Object.fromEntries(asked)).toEqual({
        from: '2027-01-12',
        to: '2027-02-11',
        durationMinutes: '30',
        practitionerRoleId: 'p1',
        page: '0',
        size: '20',
      });
      expect(text(root())).toContain('2 huecos hasta el jueves, 11 de febrero de 2027.');
      expect([...root().querySelectorAll('h4')].map(text)).toEqual([
        'martes, 12 de enero de 2027',
        'miércoles, 13 de enero de 2027',
      ]);

      options()[1].click();
      await fixture.whenStable();
      expect(field('day').value).toBe('13/01/2027');
      expect(field('time').value).toBe('10:00');
      expect(options().map((option) => option.getAttribute('aria-pressed'))).toEqual([
        'false',
        'true',
      ]);
    });

    it('asks for what the search needs instead of turning its button off', async () => {
      await open();
      write(field('durationMinutes'), '');
      await fixture.whenStable();
      press('Buscar huecos');
      await fixture.whenStable();

      expect(document.activeElement).toBe(field('durationMinutes'));
      expect(text(field('durationMinutes').closest('mat-form-field'))).toContain(
        es.forms.errors.required,
      );

      write(field('durationMinutes'), '30');
      await fixture.whenStable();
      write(field('from'), '');
      await fixture.whenStable();
      press('Buscar huecos');
      await fixture.whenStable();
      expect(document.activeElement).toBe(field('from'));
      expect(http.match((req) => req.url.endsWith('available-slots'))).toEqual([]);
    });

    it('searches for any practitioner, says whose each slot is, and keeps the list', async () => {
      await open();
      root().querySelector<HTMLInputElement>('app-slot-finder input[type=checkbox]')!.click();
      await fixture.whenStable();
      press('Buscar huecos');
      const asked = await found([
        slot('2027-01-12T09:30:00+01:00'),
        slot('2027-01-12T09:30:00+01:00', 'p2'),
      ]);
      expect(asked.has('practitionerRoleId')).toBe(false);
      expect(options().map(text)).toEqual(['09:30 · Dra. Uno', '09:30 · Dr. Dos']);

      options()[1].click();
      await fixture.whenStable();
      expect(text(field('practitionerRoleId'))).toBe('Dr. Dos');
      expect(options()).toHaveLength(2);
    });

    it('drops the slots when what they answer changes', async () => {
      await open();
      press('Buscar huecos');
      await found([slot('2027-01-12T09:30:00+01:00')]);
      write(field('durationMinutes'), '60');
      await fixture.whenStable();
      expect(options()).toHaveLength(0);

      write(field('durationMinutes'), '');
      await fixture.whenStable();
      expect(text(root())).toContain('Indica una duración válida');
    });

    it('brings more slots, once each, and takes the focus to the first new one', async () => {
      await open();
      press('Buscar huecos');
      const first = Array.from({ length: 20 }, (_, index) =>
        slot(new Date(Date.UTC(2027, 0, 12, 8, index * 5)).toISOString()),
      );
      await found(first, 21);
      press('Ver más huecos');
      const asked = await found([first[19], slot('2027-01-13T10:00:00+01:00')], 21);
      expect(asked.get('page')).toBe('1');
      await vi.waitFor(() => expect(document.activeElement).toBe(options()[20]));
      expect(options()).toHaveLength(21);
      expect(text(root())).not.toContain('Ver más huecos');
    });

    it('keeps the second pass of the hour October repeats', async () => {
      await open();
      await choosePatient();
      await choose('visitType', 'Revisión');
      write(root().querySelector<HTMLInputElement>('[formcontrolname=from]')!, '31/10/2027');
      press('Buscar huecos');
      await found([slot('2027-10-31T02:30:00+02:00'), slot('2027-10-31T02:30:00+01:00')]);
      expect(options().map(text)).toEqual(['02:30 (1.ª)', '02:30 (2.ª)']);

      options()[1].click();
      await fixture.whenStable();
      expect(options().map((option) => option.getAttribute('aria-pressed'))).toEqual([
        'false',
        'true',
      ]);
      press('Dar cita');
      await rules([], []);
      press('Dar cita igualmente', await asked('Dar cita igualmente'));
      const { req, body } = await sent();
      expect(body.startsAt).toBe('2027-10-31T01:30:00.000Z');
      req.flush(GIVEN, { status: 201, statusText: 'Created' });
      await settled();
    });

    it('says when there are none, and when the search fails', async () => {
      await open();
      press('Buscar huecos');
      await found([]);
      expect(text(root())).toContain('No hay huecos hasta el jueves, 11 de febrero de 2027.');

      press('Buscar huecos');
      (await request('available-slots')).error(new ProgressEvent('error'));
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(text(root())).toContain('No se han podido buscar los huecos.');
      });
    });

    it('searches with Enter instead of giving the appointment', async () => {
      await open();
      const enter = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true });
      root().querySelector('[formcontrolname=from]')!.dispatchEvent(enter);
      expect(enter.defaultPrevented).toBe(true);
      await found([]);
    });
  });
});
