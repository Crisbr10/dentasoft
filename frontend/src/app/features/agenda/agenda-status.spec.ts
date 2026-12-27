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
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { AppointmentSummary } from '../../api/models/appointment-summary';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { provideDates } from '../../shared/forms/dates';
import { Agenda } from './agenda';

const API = 'https://api.dentasoft.test/api/v1/clinic';

// Invented people: never real data, not even in tests (AGENTS.md).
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
  specialCase: false,
  version: 3,
};
const LUIS: AppointmentSummary = {
  ...ANA,
  id: 'cita-luis',
  patient: { givenName: 'Luis', familyName: 'Inventado', deactivated: false },
  startsAt: '2027-01-12T10:00:00Z',
  endsAt: '2027-01-12T10:30:00Z',
};
const MISSED: AppointmentSummary = { ...ANA, status: 'NO_SHOW' };
const actions = es.agenda.status.actions;

function paged(content: unknown[]) {
  return { content, page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 } };
}

/** The statuses and special cases of the agenda (M06-T05). */
describe('Agenda: the status of an appointment', () => {
  let fixture: ComponentFixture<Agenda>;
  let http: HttpTestingController;

  beforeEach(() => {
    Element.prototype.scrollIntoView = vi.fn();
    // 13:00 in Madrid: Ana's appointment started at 09:00.
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-01-12T12:00:00Z') });
    TestBed.configureTestingModule({
      imports: [Agenda, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        provideDates(),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: { roles: signal(['RECEPCION']), id: signal('c1') } },
        {
          provide: UserPreferences,
          useValue: { ensureLoaded: () => Promise.resolve(), current: () => null },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    fixture.nativeElement.remove();
    http.verify();
    vi.useRealTimers();
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
  });

  const root = () => fixture.nativeElement as HTMLElement;
  const text = (element: Element | null) => element?.textContent?.replace(/\s+/g, ' ').trim();
  const item = (id = 'cita-ana') => root().querySelector<HTMLElement>(`[data-item=${id}]`);
  const alert = () => text(root().querySelector('app-alert [role=alert]'));
  const status = () => text(root().querySelector('app-alert [role=status]'));
  const dialog = () =>
    TestBed.inject(OverlayContainer).getContainerElement().querySelector('mat-dialog-container');
  const buttons = (within: Element) => [...within.querySelectorAll('button')].map(text);
  const conflict = (code: string, title: string) =>
    [
      { type: `urn:dentasoft:problem:${code}`, title, detail: `Detalle de ${title}.` },
      { status: 409, statusText: 'Conflict' },
    ] as const;
  const ROOM_BUSY = conflict('appointment-room-busy', 'Gabinete ocupado');
  const PRACTITIONER_BUSY = conflict('appointment-practitioner-busy', 'Franja ocupada');

  async function request(path: string, method = 'GET'): Promise<TestRequest> {
    return vi.waitFor(async () => {
      await fixture.whenStable();
      return http.expectOne((req) => req.method === method && req.url.startsWith(`${API}/${path}`));
    });
  }

  async function list(...appointments: AppointmentSummary[]): Promise<void> {
    (await request('appointments')).flush(paged(appointments));
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('mat-spinner')).toBeNull();
    });
  }

  async function show(...appointments: AppointmentSummary[]): Promise<void> {
    fixture = TestBed.createComponent(Agenda);
    document.body.append(fixture.nativeElement);
    fixture.detectChanges();
    http.expectOne(API).flush({ timezone: 'Europe/Madrid' });
    (await request('practitioner-roles')).flush(
      paged([{ id: 'p1', displayName: 'Dra. Uno', agendaColor: '#2563EB', status: 'ACTIVE' }]),
    );
    (await request('locations')).flush(
      paged([
        { id: 'g1', name: 'Gabinete 1', status: 'ACTIVE' },
        { id: 'g2', name: 'Gabinete 2', status: 'ACTIVE' },
        { id: 'g3', name: 'Gabinete Cerrado', status: 'INACTIVE' },
      ]),
    );
    await list(...appointments);
  }

  /** Waits for a dialog with that title, and not for the one before it. */
  async function asked(title: string): Promise<Element> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(dialog()?.querySelector('h2') ?? null)).toBe(title);
    });
    return dialog()!;
  }

  async function open(id = 'cita-ana', title = 'Prueba, Ana'): Promise<Element> {
    item(id)!.click();
    return asked(title);
  }

  function click(label: string, within: Element = dialog()!): void {
    const button = [...within.querySelectorAll('button')].find((one) => text(one) === label);
    expect(button, label).toBeDefined();
    button!.click();
  }

  async function said(read: () => string | undefined): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(read()).not.toBe('');
    });
  }

  async function choose(option: string): Promise<void> {
    dialog()!.querySelector<HTMLElement>('mat-select')!.click();
    await fixture.whenStable();
    const container = TestBed.inject(OverlayContainer).getContainerElement();
    const options = [...container.querySelectorAll<HTMLElement>('mat-option')];
    expect(options.map(text)).toEqual(['Sin gabinete', 'Gabinete 2']);
    options.find((one) => text(one) === option)!.click();
    await fixture.whenStable();
  }

  const change = () => request('appointments/cita-ana/status', 'POST');

  it('changes in two clicks, without reading the agenda again, and keeps the focus', async () => {
    await show(ANA, LUIS);
    await open();
    click(actions.CONFIRMED);
    const sent = await change();
    expect(sent.request.body).toEqual({ status: 'CONFIRMED', version: 3 });
    sent.flush({ ...ANA, status: 'CONFIRMED', version: 4, specialCase: null });
    await said(status);

    expect(status()).toBe('Prueba, Ana, a las 09:00: la cita ha pasado a «Confirmada».');
    expect(text(item())).toContain('Confirmada');
    await vi.waitFor(() => expect(document.activeElement).toBe(item()));

    // The next change carries the new version, and only what is allowed from there is offered.
    expect(buttons(await open())).not.toContain(actions.CONFIRMED);
    click(actions.ARRIVED);
    const next = await change();
    expect(next.request.body).toEqual({ status: 'ARRIVED', version: 4 });
    next.flush({ ...ANA, status: 'ARRIVED', version: 5 });
    await vi.waitFor(() => expect(status()).toContain('En sala'));
  });

  it('offers «No presentada» only once it has started', async () => {
    vi.setSystemTime(new Date('2027-01-12T07:59:00Z'));
    await show(ANA);
    expect(buttons(await open())).toEqual(
      expect.arrayContaining([actions.CONFIRMED, actions.ARRIVED, actions.CANCELLED]),
    );
    expect(buttons(dialog()!)).not.toContain(actions.NO_SHOW);
    click(es.agenda.close);
    await vi.waitFor(() => expect(dialog()).toBeNull());

    vi.setSystemTime(new Date('2027-01-12T08:00:00Z'));
    expect(buttons(await open())).toContain(actions.NO_SHOW);
  });

  it('offers no change for one that is over', async () => {
    await show({ ...ANA, status: 'FULFILLED' });
    expect(text(await open())).not.toContain(es.agenda.status.title);
  });

  it('cancels only after asking, and leaves the focus on what remains', async () => {
    await show(ANA, LUIS);
    await open();
    click(actions.CANCELLED);
    const question = await asked(es.agenda.status.cancel.title);
    expect(text(question)).toContain('Prueba, Ana del martes, 12 de enero de 2027, a las 09:00');
    click(es.agenda.status.cancel.back);
    await vi.waitFor(() => expect(dialog()).toBeNull());
    http.expectNone((req) => req.method === 'POST');
    expect(text(item())).toContain('Programada');

    await fixture.whenStable();
    await open();
    click(actions.CANCELLED);
    await asked(es.agenda.status.cancel.title);
    click(es.agenda.status.cancel.confirm);
    const sent = await change();
    expect(sent.request.body).toEqual({ status: 'CANCELLED', version: 3 });
    sent.flush({ ...ANA, status: 'CANCELLED', version: 4 });
    await said(status);

    expect(status()).toContain('ha pasado a «Cancelada»');
    expect(item()).toBeNull();
    expect(text(root().querySelector('mat-checkbox'))).toBe('Mostrar canceladas (1)');
    await vi.waitFor(() => expect(document.activeElement).toBe(item('cita-luis')));
  });

  it('says what the backend refuses, and changes nothing', async () => {
    await show(ANA);
    await open();
    click(actions.NO_SHOW);
    (await change()).flush(...conflict('appointment-not-started', 'La cita aún no ha empezado'));
    await said(alert);
    expect(alert()).toContain('La cita aún no ha empezado');
    expect(alert()).toContain(es.agenda.status.notSaved);
    expect(text(item())).toContain('Programada');
  });

  it('reads the agenda again when someone else changed it, or the answer is lost', async () => {
    await show(ANA);
    await open();
    click(actions.CONFIRMED);
    (await change()).flush(...conflict('version-conflict', 'Cambio a la vez'));
    await list({ ...ANA, status: 'ARRIVED', version: 9 });
    expect(alert()).toBe(es.agenda.status.changed);
    await vi.waitFor(() => expect(text(item())).toContain('En sala'));

    await open();
    click(actions.IN_PROGRESS);
    (await change()).error(new ProgressEvent('error'));
    await list({ ...ANA, status: 'IN_PROGRESS', version: 10 });
    await vi.waitFor(() => expect(text(item())).toContain('En curso'));
    expect(alert()).toBe(es.agenda.status.unsure);
  });

  it('changes the appointment as it was when it was opened, not as it is since', async () => {
    await show(ANA);
    await open();
    click(actions.CONFIRMED);
    (await change()).error(new ProgressEvent('error'));
    const reread = await request('appointments');
    await open();
    reread.flush(paged([{ ...ANA, status: 'ARRIVED', version: 9 }]));
    await vi.waitFor(() => expect(text(item())).toContain('En sala'));

    click(actions.NO_SHOW);
    const sent = await change();
    expect(sent.request.body).toEqual({ status: 'NO_SHOW', version: 3 });
    sent.flush(...conflict('version-conflict', 'Cambio a la vez'));
    await list({ ...ANA, status: 'ARRIVED', version: 9 });
    expect(alert()).toBe(es.agenda.status.changed);
  });

  describe('of a patient who comes after being missed', () => {
    async function arrive(): Promise<void> {
      await show(MISSED);
      await open();
      click(actions.ARRIVED);
    }

    it('comes back the same day, and not another one', async () => {
      await arrive();
      const sent = await change();
      expect(sent.request.body).toEqual({ status: 'ARRIVED', version: 3 });
      sent.flush({ ...ANA, status: 'ARRIVED', version: 4 });
      await said(status);
      expect(text(item())).toContain('En sala');
    });

    it('offers nothing the next day', async () => {
      await show(MISSED);
      vi.setSystemTime(new Date('2027-01-12T23:00:00Z'));
      expect(text(await open())).not.toContain(es.agenda.status.title);
    });

    it('is a special case when the practitioner is busy, only with a reason', async () => {
      await arrive();
      (await change()).flush(...PRACTITIONER_BUSY);
      const question = await asked(es.agenda.special.title);
      click(es.agenda.special.arrive.confirm);
      await fixture.whenStable();
      http.expectNone((req) => req.method === 'POST');

      const reason = question.querySelector('textarea')!;
      reason.value = ' Ha llegado tarde ';
      reason.dispatchEvent(new Event('input', { bubbles: true }));
      click(es.agenda.special.arrive.confirm);
      const sent = await change();
      expect(sent.request.body).toEqual({
        status: 'ARRIVED',
        version: 3,
        specialCase: { reason: 'Ha llegado tarde' },
      });
      sent.flush({ ...ANA, status: 'ARRIVED', version: 4, specialCase: { reason: 'x' } });
      await said(status);
      expect(text(item())).toContain('En sala · Caso especial');
    });

    it('stays missed if no special case is wanted', async () => {
      await arrive();
      (await change()).flush(...PRACTITIONER_BUSY);
      await asked(es.agenda.special.title);
      click(es.agenda.special.arrive.back);
      await said(status);
      expect(status()).toBe(es.agenda.status.stays);
      expect(text(item())).toContain('No presentada');
    });

    it('takes another room, or none, when its own is busy, and then the special case', async () => {
      await arrive();
      (await change()).flush(...ROOM_BUSY);
      await asked(es.agenda.arrivalRoom.title);
      // Nothing is chosen by itself.
      click(es.agenda.arrivalRoom.confirm);
      await fixture.whenStable();
      http.expectNone((req) => req.method === 'PUT');
      await choose('Sin gabinete');
      click(es.agenda.arrivalRoom.confirm);
      const room = await request('appointments/cita-ana/location', 'PUT');
      expect(room.request.body).toEqual({ version: 3 });
      room.flush({ ...MISSED, locationId: null, version: 4 });

      const again = await change();
      expect(again.request.body).toEqual({ status: 'ARRIVED', version: 4 });
      again.flush(...PRACTITIONER_BUSY);
      const question = await asked(es.agenda.special.title);
      const reason = question.querySelector('textarea')!;
      reason.value = 'Urgencia';
      reason.dispatchEvent(new Event('input', { bubbles: true }));
      click(es.agenda.special.arrive.confirm);
      const last = await change();
      expect(last.request.body).toEqual({
        status: 'ARRIVED',
        version: 4,
        specialCase: { reason: 'Urgencia' },
      });
      last.flush({
        ...ANA,
        locationId: null,
        status: 'ARRIVED',
        version: 5,
        specialCase: { reason: 'Urgencia' },
      });
      await said(status);
      expect(text(item())).toContain('Sin gabinete');
    });

    it('says that the room did change if the user stops halfway', async () => {
      await arrive();
      (await change()).flush(...ROOM_BUSY);
      await asked(es.agenda.arrivalRoom.title);
      await choose('Gabinete 2');
      click(es.agenda.arrivalRoom.confirm);
      const room = await request('appointments/cita-ana/location', 'PUT');
      expect(room.request.body).toEqual({ version: 3, locationId: 'g2' });
      room.flush({ ...MISSED, locationId: 'g2', version: 4 });
      (await change()).flush(...PRACTITIONER_BUSY);
      await asked(es.agenda.special.title);
      click(es.agenda.special.arrive.back);
      await said(status);

      expect(status()).toBe(
        'La cita sigue como no presentada, pero su gabinete ha cambiado: Gabinete 2.',
      );
      expect(text(item())).toContain('No presentada');
      expect(text(item())).toContain('Gabinete 2');
    });

    it('does not say that it is still missed when nobody knows', async () => {
      await arrive();
      (await change()).flush(...ROOM_BUSY);
      await asked(es.agenda.arrivalRoom.title);
      await choose('Gabinete 2');
      click(es.agenda.arrivalRoom.confirm);
      (await request('appointments/cita-ana/location', 'PUT')).flush({
        ...MISSED,
        locationId: 'g2',
        version: 4,
      });
      (await change()).error(new ProgressEvent('error'));
      await list({ ...ANA, status: 'ARRIVED', locationId: 'g2', version: 5 });

      await vi.waitFor(() => expect(text(item())).toContain('En sala'));
      expect(alert()).toBe(es.agenda.status.unsure);
      expect(status()).toBe('');
    });

    it('says why when the room cannot be given', async () => {
      await arrive();
      (await change()).flush(...ROOM_BUSY);
      await asked(es.agenda.arrivalRoom.title);
      await choose('Gabinete 2');
      click(es.agenda.arrivalRoom.confirm);
      (await request('appointments/cita-ana/location', 'PUT')).flush(
        ...conflict('location-unavailable', 'Gabinete no disponible'),
      );
      await said(alert);
      expect(alert()).toContain('Gabinete no disponible');
      expect(text(item())).toContain('Gabinete 1');
    });

    it('sends nothing if no room is chosen', async () => {
      await arrive();
      (await change()).flush(...ROOM_BUSY);
      await asked(es.agenda.arrivalRoom.title);
      click(es.agenda.arrivalRoom.back);
      await said(status);
      expect(status()).toBe(es.agenda.status.stays);
    });
  });

  describe('that is a special case', () => {
    const mark = () => request('appointments/cita-ana/special-case');
    const shown = () => text(dialog()!.querySelector('app-special-case-mark'));

    it('shows its reason, who marked it and when, on the clock of the clinic', async () => {
      await show({ ...ANA, specialCase: true });
      await open();
      (await mark()).flush({
        reason: 'Urgencia\nCon dolor',
        markedByName: 'Recepción Pruebas',
        markedAt: '2027-01-11T23:30:00Z',
      });
      await vi.waitFor(() => expect(shown()).toContain('Urgencia Con dolor'));
      expect(shown()).toContain('Recepción Pruebas');
      expect(shown()).toContain('martes, 12 de enero de 2027, a las 00:30');
    });

    it('says when the name is not known, and tries again after a failure', async () => {
      await show({ ...ANA, specialCase: true });
      await open();
      (await mark()).flush(null, { status: 500, statusText: 'Error' });
      await vi.waitFor(() => expect(shown()).toContain(es.states.failed));
      click(es.states.retry);
      (await mark()).flush({
        reason: 'Urgencia',
        markedByName: null,
        markedAt: '2027-01-12T08:00:00Z',
      });
      await vi.waitFor(() => expect(shown()).toContain(es.agenda.mark.unknown));
    });

    it('says so when it no longer is one', async () => {
      await show({ ...ANA, specialCase: true });
      await open();
      (await mark()).flush(null, { status: 404, statusText: 'Not Found' });
      await vi.waitFor(() => expect(shown()).toContain(es.agenda.mark.gone));
    });
  });
});
