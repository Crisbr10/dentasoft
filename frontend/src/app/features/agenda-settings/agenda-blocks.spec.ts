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
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { AgendaBlocks } from './agenda-blocks';

const API = 'https://api.dentasoft.test/api/v1/clinic';
const BLOCKS = `${API}/agenda-blocks`;
const TEXTS = es.agendaSettings.blocks;

const ALBA = { id: 'p-1', displayName: 'Dra. Alba Prueba', status: 'ACTIVE' };
const BRUNO = { id: 'p-2', displayName: 'Dr. Bruno Prueba', status: 'ACTIVE' };
const GONE = { id: 'p-3', displayName: 'Dra. Carla Prueba', status: 'INACTIVE' };
const ROOM = { id: 'l-1', name: 'Gabinete 1', status: 'ACTIVE' };

/** As the backend sends it: null for the references its scope does not have. */
const HOLIDAY = {
  id: 'b-1',
  scope: 'CLINIC',
  practitionerRoleId: null,
  locationId: null,
  reason: 'HOLIDAY',
  startsAt: '2027-02-28T23:00:00Z',
  endsAt: '2027-03-01T23:00:00Z',
  version: 2,
};
const ALBAS = {
  ...HOLIDAY,
  id: 'b-2',
  scope: 'PRACTITIONER',
  practitionerRoleId: 'p-1',
  reason: 'TRAINING',
  startsAt: '2027-03-03T15:00:00Z',
  endsAt: '2027-03-03T17:30:00Z',
};
const GONES = {
  ...ALBAS,
  id: 'b-3',
  practitionerRoleId: 'p-3',
  reason: 'VACATION',
  startsAt: '2027-07-31T22:00:00Z',
  endsAt: '2027-08-31T22:00:00Z',
};
const ROOMS = { ...HOLIDAY, id: 'b-4', scope: 'ROOM', locationId: 'l-1', reason: 'OTHER' };

const APPOINTMENTS = [
  {
    id: 'a-1',
    practitionerRoleId: 'p-1',
    locationId: 'l-1',
    startsAt: '2027-03-01T08:00:00Z',
    endsAt: '2027-03-01T08:45:00Z',
  },
  {
    id: 'a-2',
    practitionerRoleId: 'p-2',
    locationId: null,
    startsAt: '2027-03-01T10:00:00Z',
    endsAt: '2027-03-01T10:30:00Z',
  },
];

describe('AgendaBlocks', () => {
  let fixture: ComponentFixture<AgendaBlocks>;
  let http: HttpTestingController;
  let roles: ReturnType<typeof signal<readonly ClinicRole[]>>;
  let clinicId: ReturnType<typeof signal<string | null>>;

  beforeEach(() => {
    // Already 12 January in Madrid.
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-01-11T23:30:00Z') });
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    clinicId = signal<string | null>('clinic-1');
    TestBed.configureTestingModule({
      imports: [AgendaBlocks, MatIconTestingModule, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: { roles, id: clinicId } },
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
  const text = (element: Element | null | undefined) =>
    element?.textContent?.replace(/\s+/g, ' ').trim() ?? '';
  const rows = () =>
    [...root().querySelectorAll('tbody tr')].map((row) =>
      [...row.children].slice(0, 3).map((cell) => text(cell)),
    );
  const form = () => root().querySelector('form');
  const field = (name: string) =>
    form()!.querySelector<HTMLInputElement>(`input[formcontrolname="${name}"]`)!;
  const select = (name: string) =>
    form()!.querySelector<HTMLElement>(`mat-select[formcontrolname="${name}"]`)!;

  async function shows(expected: string): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).toContain(expected);
    });
  }

  async function request(method: string, url: string): Promise<TestRequest> {
    return vi.waitFor(async () => {
      await fixture.whenStable();
      return http.expectOne((req) => req.method === method && req.url === url);
    });
  }

  const paged = (content: unknown[]) => ({
    content,
    page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 },
  });

  async function open(own?: string): Promise<void> {
    fixture = TestBed.createComponent(AgendaBlocks);
    fixture.detectChanges();
    (await request('GET', API)).flush({ timezone: 'Europe/Madrid' });
    (await request('GET', `${API}/practitioner-roles`)).flush(paged([ALBA, BRUNO, GONE]));
    (await request('GET', `${API}/locations`)).flush(paged([ROOM]));
    if (roles().some((role) => role === 'ODONTOLOGO' || role === 'HIGIENISTA')) {
      const mine = await request('GET', `${API}/practitioner-roles/me/agenda-color`);
      if (own) {
        mine.flush({ practitionerId: own });
      } else {
        mine.flush(null, { status: 404, statusText: 'Not Found' });
      }
    }
  }

  /** Answers the list, and returns the period it asked for. */
  async function answer(blocks: unknown[] = [HOLIDAY, ALBAS, GONES, ROOMS]) {
    const sent = await request('GET', BLOCKS);
    sent.flush(blocks);
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).not.toContain(TEXTS.loading);
    });
    return { from: sent.request.params.get('from'), to: sent.request.params.get('to') };
  }

  function press(label: string, within: Element = root(), index = 0): void {
    const found = [...within.querySelectorAll('button')].filter((button) => text(button) === label);
    expect(found.length, label).toBeGreaterThan(index);
    found[index].click();
  }

  /** Waits for the button, not only for the dialog: it is there before its content. */
  async function confirmWith(label: string): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(overlay().querySelector('app-confirm-dialog'))).toContain(label);
    });
    press(label, overlay().querySelector('app-confirm-dialog')!);
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(overlay().querySelector('app-confirm-dialog')).toBeNull();
    });
  }

  async function options(name: string): Promise<HTMLElement[]> {
    select(name).click();
    await fixture.whenStable();
    // The panel of the last select may still be closing.
    const panel = [...overlay().querySelectorAll('.mat-mdc-select-panel')].at(-1);
    return [...panel!.querySelectorAll<HTMLElement>('mat-option')];
  }

  async function pick(name: string, option: string): Promise<void> {
    (await options(name)).find((candidate) => text(candidate) === option)!.click();
    await fixture.whenStable();
  }

  async function type(input: HTMLInputElement, value: string): Promise<void> {
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('change'));
    input.dispatchEvent(new Event('blur'));
    await fixture.whenStable();
  }

  async function hourly(): Promise<void> {
    form()!.querySelector<HTMLInputElement>('input[type="checkbox"]')!.click();
    await fixture.whenStable();
  }

  it('lists a year from today in the clinic, with whom each block is of', async () => {
    await open();
    expect(await answer()).toEqual({
      from: '2027-01-11T23:00:00.000Z',
      to: '2028-01-11T23:00:00.000Z',
    });
    expect(text(root())).toContain('Se muestra un año, hasta el 11/01/2028.');
    expect(rows()).toEqual([
      ['01/03/2027', 'Toda la clínica', 'Festivo'],
      ['03/03/2027, de 16:00 a 18:30', 'Dra. Alba Prueba', 'Formación'],
      ['Del 01/08/2027 al 31/08/2027', 'Dra. Carla Prueba', 'Vacaciones'],
      ['01/03/2027', 'Gabinete 1', 'Otro'],
    ]);
  });

  it('lists from another day', async () => {
    await open();
    await answer([]);
    expect(text(root())).toContain(TEXTS.empty);
    await type(root().querySelector<HTMLInputElement>('[data-blocks-from]')!, '01/07/2026');
    expect((await answer()).from).toBe('2026-06-30T22:00:00.000Z');
  });

  it.each([['RECEPCION'], ['ADMIN_CLINICA']] as const)('lets %s manage all', async (role) => {
    roles.set([role]);
    await open();
    await answer();
    expect([...root().querySelectorAll('tbody button')]).toHaveLength(8);
    const offered = (await options('scope')).map((option) => text(option));
    expect(offered).toEqual(Object.values(TEXTS.scopes));
  });

  it.each([['ODONTOLOGO'], ['HIGIENISTA']] as const)(
    'lets a practitioner (%s) manage only their own',
    async (role) => {
      roles.set([role]);
      await open('p-1');
      await answer();
      expect(text(root())).toContain(TEXTS.ownOnly);
      expect(
        [...root().querySelectorAll('tbody tr')].map(
          (row) => row.querySelectorAll('button').length,
        ),
      ).toEqual([0, 2, 0, 0]);
      expect((await options('scope')).map((option) => text(option))).toEqual([
        TEXTS.scopes.PRACTITIONER,
      ]);
      expect(text(select('practitionerRoleId'))).toContain(ALBA.displayName);
    },
  );

  it('lets a practitioner without a record only look', async () => {
    roles.set(['ODONTOLOGO']);
    await open();
    await answer();
    expect(rows()).toHaveLength(4);
    expect(form()).toBeNull();
    expect(root().querySelectorAll('tbody button')).toHaveLength(0);
    expect(text(root())).toContain(TEXTS.viewOnly);
  });

  it('adds a holiday from midnight to midnight, and shows the appointments it overlaps', async () => {
    await open();
    await answer([]);
    await pick('scope', TEXTS.scopes.CLINIC);
    await pick('reason', TEXTS.reasons.HOLIDAY);
    await type(field('startsOn'), '01/03/2027');
    expect(field('endsOn').value).toBe('01/03/2027');
    press(TEXTS.form.create);
    const sent = await request('POST', BLOCKS);
    expect(sent.request.body).toEqual({
      scope: 'CLINIC',
      reason: 'HOLIDAY',
      startsAt: '2027-02-28T23:00:00.000Z',
      endsAt: '2027-03-01T23:00:00.000Z',
    });
    sent.flush({ block: HOLIDAY, affectedAppointments: APPOINTMENTS });
    await answer([HOLIDAY]);

    await shows(TEXTS.notices.created);
    expect(text(root())).toContain('pisaba 2 citas. No se han cancelado');
    expect(text(root())).toContain('09:00–09:45 · Dra. Alba Prueba · Gabinete 1');
    expect(text(root())).toContain('11:00–11:30 · Dr. Bruno Prueba · Sin gabinete');
    const links = [...root().querySelectorAll<HTMLAnchorElement>('app-affected-appointments a')];
    expect(links.map((link) => link.getAttribute('href'))).toEqual(['/agenda?dia=2027-03-01']);

    // The next holiday only needs its day.
    expect(text(select('scope'))).toContain(TEXTS.scopes.CLINIC);
    expect(text(select('reason'))).toContain(TEXTS.reasons.HOLIDAY);
    expect(field('startsOn').value).toBe('');
    expect(field('endsOn').value).toBe('');
  });

  it.each([
    ['28/03/2027', '2027-03-27T23:00:00.000Z', '2027-03-28T22:00:00.000Z'],
    ['31/10/2027', '2027-10-30T22:00:00.000Z', '2027-10-31T23:00:00.000Z'],
  ])('blocks all of %s, when the clock changes', async (day, startsAt, endsAt) => {
    await open();
    await answer([]);
    await pick('scope', TEXTS.scopes.ROOM);
    await pick('locationId', ROOM.name);
    await pick('reason', TEXTS.reasons.OTHER);
    await type(field('startsOn'), day);
    press(TEXTS.form.create);
    const sent = await request('POST', BLOCKS);
    expect(sent.request.body).toEqual({
      scope: 'ROOM',
      locationId: 'l-1',
      reason: 'OTHER',
      startsAt,
      endsAt,
    });
    sent.flush({ block: { ...ROOMS, startsAt, endsAt }, affectedAppointments: [] });
    await answer([{ ...ROOMS, startsAt, endsAt }]);
    await shows(TEXTS.notices.created);
    expect(rows()[0][0]).toBe(day);
    expect(root().querySelector('app-affected-appointments a')).toBeNull();
  });

  it('adds some hours of an active practitioner, and says when it is not in the list', async () => {
    await open();
    await answer([]);
    await pick('scope', TEXTS.scopes.PRACTITIONER);
    expect((await options('practitionerRoleId')).map((option) => text(option))).toEqual([
      ALBA.displayName,
      BRUNO.displayName,
    ]);
    [...overlay().querySelectorAll<HTMLElement>('mat-option')].at(-1)!.click();
    await pick('reason', TEXTS.reasons.TRAINING);
    await hourly();
    await type(field('startsOn'), '03/02/2029');
    await type(field('startTime'), '16:00');
    await type(field('endTime'), '18:30');
    press(TEXTS.form.create);
    const sent = await request('POST', BLOCKS);
    expect(sent.request.body).toEqual({
      scope: 'PRACTITIONER',
      practitionerRoleId: 'p-2',
      reason: 'TRAINING',
      startsAt: '2029-02-03T15:00:00.000Z',
      endsAt: '2029-02-03T17:30:00.000Z',
    });
    sent.flush({ block: { ...ALBAS, id: 'b-9' }, affectedAppointments: [] });
    await answer([]);
    await shows(TEXTS.notices.createdOutside);
  });

  it('does not send a block that ends before it starts, nor an hour that does not exist', async () => {
    await open();
    await answer([]);
    await pick('scope', TEXTS.scopes.CLINIC);
    await pick('reason', TEXTS.reasons.OTHER);
    await hourly();
    await type(field('startsOn'), '28/03/2027');
    await type(field('startTime'), '02:30');
    await type(field('endTime'), '05:00');
    const create = [...form()!.querySelectorAll('button')].find(
      (button) => text(button) === TEXTS.form.create,
    )!;
    expect(text(form())).toContain(TEXTS.form.skippedHour);
    expect(create.disabled).toBe(true);

    await type(field('startTime'), '06:00');
    expect(text(form())).toContain(TEXTS.form.endsBeforeStart);
    expect(create.disabled).toBe(true);

    await type(field('startTime'), '04:00');
    expect(create.disabled).toBe(false);
  });

  it('changes the period of a block, never whom it blocks', async () => {
    await open();
    await answer();
    press(TEXTS.edit, root(), 2);
    await fixture.whenStable();
    expect(text(select('practitionerRoleId'))).toContain(GONE.displayName);
    expect(select('scope').getAttribute('aria-disabled')).toBe('true');
    expect(select('practitionerRoleId').getAttribute('aria-disabled')).toBe('true');

    await type(field('endsOn'), '15/08/2027');
    press(es.forms.save);
    const sent = await request('PUT', `${BLOCKS}/b-3`);
    expect(sent.request.body).toEqual({
      reason: 'VACATION',
      startsAt: '2027-07-31T22:00:00.000Z',
      endsAt: '2027-08-15T22:00:00.000Z',
      version: 2,
    });
    sent.flush({ block: { ...GONES, version: 3 }, affectedAppointments: [APPOINTMENTS[0]] });
    await answer();
    await shows(TEXTS.notices.updated);
    expect(text(root())).toContain(TEXTS.affected.one);
    expect(text(form())).toContain(TEXTS.form.create);
  });

  it('keeps the exact instants of the hours that were not changed', async () => {
    // From the second 02:30 of the night the clock goes back.
    const night = { ...ALBAS, startsAt: '2027-10-31T01:30:00Z', endsAt: '2027-10-31T08:00:00Z' };
    await open();
    await answer([night]);
    press(TEXTS.edit);
    await fixture.whenStable();
    await type(field('endTime'), '10:00');
    press(es.forms.save);
    const sent = await request('PUT', `${BLOCKS}/b-2`);
    expect(sent.request.body).toMatchObject({
      startsAt: '2027-10-31T01:30:00Z',
      endsAt: '2027-10-31T09:00:00.000Z',
    });
    sent.flush({ block: night, affectedAppointments: [] });
    await answer([night]);
  });

  it('reads the list again when someone else changed the block', async () => {
    await open();
    await answer();
    press(TEXTS.edit);
    await fixture.whenStable();
    await pick('reason', TEXTS.reasons.OTHER);
    press(es.forms.save);
    (await request('PUT', `${BLOCKS}/b-1`)).flush(
      { type: 'urn:dentasoft:problem:version-conflict', title: 'Datos modificados', detail: 'Ya.' },
      { status: 409, statusText: 'Conflict' },
    );
    await answer([]);
    expect(rows()).toHaveLength(0);
    expect(text(form())).toContain('Datos modificados');
  });

  it('removes a block once confirmed, with the version on screen', async () => {
    await open();
    await answer();
    press(TEXTS.remove);
    await vi.waitFor(() =>
      expect(text(overlay())).toContain('Toda la clínica, 01/03/2027: se volverán a ofrecer'),
    );
    await confirmWith(TEXTS.removeConfirm.confirm);
    const sent = await request('POST', `${BLOCKS}/b-1/removal`);
    expect(sent.request.body).toEqual({ version: 2 });
    sent.flush(null, { status: 204, statusText: 'No Content' });
    await answer([ALBAS]);
    await shows(TEXTS.notices.removed);
    expect(rows()).toHaveLength(1);
  });

  it('asks before losing the form when another block is to be changed', async () => {
    await open();
    await answer();
    await type(field('startsOn'), '01/03/2027');
    press(TEXTS.edit);
    await confirmWith(es.dialogs.cancel);
    expect(field('startsOn').value).toBe('01/03/2027');
    expect(text(form())).toContain(TEXTS.form.create);
    press(TEXTS.edit);
    await confirmWith(TEXTS.discardConfirm.confirm);
    expect(text(form())).toContain(es.forms.save);
  });

  it('still shows the overlapped appointments on coming back, only in their clinic', async () => {
    await open();
    await answer();
    press(TEXTS.edit);
    await fixture.whenStable();
    await pick('reason', TEXTS.reasons.OTHER);
    press(es.forms.save);
    (await request('PUT', `${BLOCKS}/b-1`)).flush({
      block: HOLIDAY,
      affectedAppointments: APPOINTMENTS,
    });
    await answer();
    fixture.destroy();

    await open();
    await answer();
    expect(text(root())).toContain('pisaba 2 citas');
    clinicId.set('clinic-2');
    await fixture.whenStable();
    expect(text(root())).not.toContain('pisaba');
    clinicId.set('clinic-1');
    await fixture.whenStable();
    press(TEXTS.affected.dismiss);
    await fixture.whenStable();
    expect(text(root())).not.toContain('pisaba');
  });

  it('offers to try again when the blocks cannot be read', async () => {
    await open();
    (await request('GET', BLOCKS)).flush(null, { status: 503, statusText: 'Unavailable' });
    await shows(TEXTS.loadError);
    press(es.agendaSettings.retry);
    await answer();
    expect(rows()).toHaveLength(4);
  });
});
