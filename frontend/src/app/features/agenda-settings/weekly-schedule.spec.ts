import { provideRouter } from '@angular/router';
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

import { expectRefused } from '../../../testing/form-actions';
import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { WeeklySchedule } from './weekly-schedule';

const API = 'https://api.dentasoft.test/api/v1/clinic';
const SCHEDULES = `${API}/practitioner-schedules`;
const TEXTS = es.agendaSettings.schedule;

const ALBA = { id: 'p-1', displayName: 'Dra. Alba Prueba', status: 'ACTIVE' };
const BRUNO = { id: 'p-2', displayName: 'Dr. Bruno Prueba', status: 'ACTIVE' };

/** As the backend sends it: with seconds, and null for no end. */
const MONDAY = {
  id: 's-1',
  practitionerRoleId: 'p-1',
  dayOfWeek: 'MONDAY',
  startTime: '09:00:00',
  endTime: '14:00:00',
  validFrom: '2026-09-01',
  validTo: null,
  version: 3,
};
const OVER = {
  ...MONDAY,
  id: 's-2',
  dayOfWeek: 'TUESDAY',
  validFrom: '2026-01-01',
  validTo: '2026-08-31',
  version: 0,
};

const CONFLICT = {
  type: 'urn:dentasoft:problem:version-conflict',
  title: 'Datos modificados por otra persona',
  detail: 'Alguien ha cambiado estos datos.',
};

describe('WeeklySchedule', () => {
  let fixture: ComponentFixture<WeeklySchedule>;
  let http: HttpTestingController;
  let roles: ReturnType<typeof signal<readonly ClinicRole[]>>;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-01-11T23:30:00Z') });
    roles = signal<readonly ClinicRole[]>(['ADMIN_CLINICA']);
    TestBed.configureTestingModule({
      imports: [WeeklySchedule, MatIconTestingModule, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideRouter([]),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: { roles } },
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

  async function request(method: string, url: string): Promise<TestRequest> {
    return vi.waitFor(async () => {
      await fixture.whenStable();
      return http.expectOne((req) => req.method === method && req.url === url);
    });
  }

  function paged(content: unknown[]) {
    return {
      content,
      page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 },
    };
  }

  /** Opens the section up to where it asks for the slots; `own`, the user's record or none. */
  async function open(practitioners: unknown[] = [ALBA, BRUNO], own?: string): Promise<void> {
    fixture = TestBed.createComponent(WeeklySchedule);
    fixture.detectChanges();
    (await request('GET', API)).flush({ timezone: 'Europe/Madrid' });
    (await request('GET', `${API}/hours-of-operation`)).flush([
      { dayOfWeek: 'MONDAY', openingTime: '09:00:00', closingTime: '14:00:00' },
    ]);
    const list = await request('GET', `${API}/practitioner-roles`);
    expect(list.request.params.get('status')).toBe('ACTIVE');
    list.flush(paged(practitioners));
    if (roles().some((role) => role === 'ODONTOLOGO' || role === 'HIGIENISTA')) {
      const mine = await request('GET', `${API}/practitioner-roles/me/agenda-color`);
      if (own) {
        mine.flush({ practitionerId: own });
      } else {
        mine.flush(null, { status: 404, statusText: 'Not Found' });
      }
    }
    await fixture.whenStable();
  }

  /** Waits until the answer is on screen. */
  function loaded(): Promise<void> {
    return vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).not.toContain(TEXTS.loading);
    });
  }

  /** Answers the list, and returns whose it asked for. */
  async function answer(slots: unknown[] = [MONDAY, OVER]): Promise<string | null> {
    const sent = await request('GET', SCHEDULES);
    sent.flush(slots);
    await loaded();
    return sent.request.params.get('practitionerRoleId');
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

  async function pick(select: HTMLElement, option: string): Promise<void> {
    select.click();
    await fixture.whenStable();
    const found = [...overlay().querySelectorAll<HTMLElement>('mat-option')].find(
      (candidate) => text(candidate) === option,
    );
    found!.click();
    await fixture.whenStable();
  }

  const practitionerSelect = () => root().querySelector<HTMLElement>('app-form-grid mat-select')!;
  const daySelect = () => form()!.querySelector<HTMLElement>('mat-select')!;
  const field = (name: string) =>
    form()!.querySelector<HTMLInputElement>(`input[formcontrolname="${name}"]`)!;

  async function type(name: string, value: string): Promise<void> {
    field(name).value = value;
    field(name).dispatchEvent(new Event('input'));
    field(name).dispatchEvent(new Event('blur'));
    await fixture.whenStable();
  }

  it('shows the slots of the first practitioner, and which ones are over', async () => {
    await open();
    expect(await answer()).toBe('p-1');

    expect(rows()).toEqual([
      ['Lunes', '09:00–14:00', 'Desde el 01/09/2026'],
      ['Martes', '09:00–14:00', 'Del 01/01/2026 al 31/08/2026 (terminada)'],
    ]);
    expect(form()).not.toBeNull();
  });

  it('opens a practitioner on their own schedule, which they change', async () => {
    roles.set(['HIGIENISTA']);
    await open([ALBA, BRUNO], 'p-2');
    expect(await answer()).toBe('p-2');
    expect(form()).not.toBeNull();

    await pick(practitionerSelect(), ALBA.displayName);
    expect(await answer()).toBe('p-1');
    expect(form()).toBeNull();
    expect(rows()).toHaveLength(2);
    expect(text(root())).toContain(TEXTS.viewOnly);
    expect(text(root())).not.toContain(TEXTS.remove);
  });

  it('lets a dentist without a record of their own only look', async () => {
    roles.set(['ODONTOLOGO']);
    await open();
    await answer();
    expect(form()).toBeNull();
    expect(text(root())).toContain(TEXTS.viewOnly);
  });

  it('lets reception only look, without asking for a record of theirs', async () => {
    roles.set(['RECEPCION']);
    await open();
    await answer();
    expect(form()).toBeNull();
    expect(root().querySelectorAll('tbody button')).toHaveLength(0);
  });

  it('adds a slot from today in the clinic, and keeps its hours for the next day', async () => {
    await open();
    await answer([]);
    expect(text(root())).toContain(TEXTS.empty);
    // 23:30 UTC on the 11th is already the 12th in Madrid.
    expect(field('validFrom').value).toBe('12/01/2027');

    await pick(daySelect(), 'Lunes');
    expect(text(form())).toContain('La clínica abre 09:00–14:00.');
    await type('startTime', '09:00');
    await type('endTime', '13:30');
    press(TEXTS.form.create);
    const sent = await request('POST', SCHEDULES);
    expect(sent.request.body).toEqual({
      practitionerRoleId: 'p-1',
      dayOfWeek: 'MONDAY',
      startTime: '09:00',
      endTime: '13:30',
      validFrom: '2027-01-12',
    });
    sent.flush({ ...MONDAY, id: 's-9' });
    await answer([MONDAY]);

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).toContain(TEXTS.notices.created);
    });
    expect(rows()).toHaveLength(1);
    expect(field('startTime').value).toBe('09:00');
    expect(field('endTime').value).toBe('13:30');
    expect(text(daySelect())).not.toContain('Lunes');
  });

  it('says that the clinic is closed on the day chosen', async () => {
    await open();
    await answer();
    await pick(daySelect(), 'Domingo');
    expect(text(form())).toContain(TEXTS.form.closed);
    const link = form()!.querySelector('a');
    expect(text(link)).toBe(TEXTS.form.openingHours);
    expect(link?.getAttribute('href')).toBe('/configuracion/clinica#horario');

    await pick(daySelect(), 'Lunes');
    expect(form()!.querySelector('a')).toBeNull();
  });

  it('tells a practitioner whom to ask to open a closed day, without a link', async () => {
    roles.set(['ODONTOLOGO']);
    await open([ALBA, BRUNO], 'p-2');
    await answer();
    await pick(daySelect(), 'Domingo');
    expect(text(form())).toContain(TEXTS.form.closedAsk);
    expect(form()!.querySelector('a')).toBeNull();
  });

  it('does not send a slot that ends before it starts', async () => {
    await open();
    await answer();
    await pick(daySelect(), 'Lunes');
    await type('startTime', '13:00');
    await type('endTime', '09:00');
    expect(text(form())).toContain(TEXTS.form.endsBeforeStart);
    await expectRefused(form()!, () => fixture.whenStable());
    expect(document.activeElement).toBe(field('endTime'));
  });

  it('changes the times and the last day of a slot, never its day', async () => {
    await open();
    await answer();
    press(TEXTS.edit);
    await fixture.whenStable();
    expect(text(daySelect())).toContain('Lunes');
    expect(daySelect().getAttribute('aria-disabled')).toBe('true');
    expect(field('startTime').value).toBe('09:00');

    await type('validTo', '31/01/2027');
    press(es.forms.save);
    const sent = await request('PUT', `${SCHEDULES}/s-1`);
    expect(sent.request.body).toEqual({
      startTime: '09:00',
      endTime: '14:00',
      validFrom: '2026-09-01',
      validTo: '2027-01-31',
      version: 3,
    });
    sent.flush({ ...MONDAY, validTo: '2027-01-31', version: 4 });
    await answer([{ ...MONDAY, validTo: '2027-01-31', version: 4 }]);

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).toContain(TEXTS.notices.updated);
    });
    expect(rows()[0][2]).toBe('Del 01/09/2026 al 31/01/2027');
    expect(text(form())).toContain(TEXTS.form.create);
  });

  it('explains an overlap and keeps what was typed', async () => {
    await open();
    await answer();
    await pick(daySelect(), 'Lunes');
    await type('startTime', '10:00');
    await type('endTime', '12:00');
    press(TEXTS.form.create);
    (await request('POST', SCHEDULES)).flush(
      { type: 'urn:dentasoft:problem:schedule-overlap', title: 'Franjas solapadas', detail: 'Ya.' },
      { status: 409, statusText: 'Conflict' },
    );
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(form())).toContain('Franjas solapadas');
    });
    expect(field('startTime').value).toBe('10:00');
  });

  it('reads the slots again when someone else changed the one being saved', async () => {
    await open();
    await answer();
    press(TEXTS.edit);
    await fixture.whenStable();
    await type('endTime', '13:00');
    press(es.forms.save);
    (await request('PUT', `${SCHEDULES}/s-1`)).flush(CONFLICT, {
      status: 409,
      statusText: 'Conflict',
    });
    await answer([{ ...MONDAY, endTime: '12:00:00', version: 4 }]);

    expect(rows()[0][1]).toBe('09:00–12:00');
    expect(text(form())).toContain(CONFLICT.title);
    expect(field('endTime').value).toBe('13:00');
  });

  it('removes a slot once confirmed, with the version on screen', async () => {
    await open();
    await answer();
    press(TEXTS.remove);
    await confirmWith(es.dialogs.cancel);
    http.expectNone(`${SCHEDULES}/s-1/removal`);

    press(TEXTS.remove);
    await vi.waitFor(() =>
      expect(text(overlay())).toContain('Lunes, de 09:00 a 14:00: se quitará del horario de Dra.'),
    );
    await confirmWith(TEXTS.removeConfirm.confirm);
    const sent = await request('POST', `${SCHEDULES}/s-1/removal`);
    expect(sent.request.body).toEqual({ version: 3 });
    sent.flush(null, { status: 204, statusText: 'No Content' });
    await answer([OVER]);

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).toContain(TEXTS.notices.removed);
    });
    expect(rows()).toHaveLength(1);
  });

  it('asks before losing the form when another practitioner is chosen', async () => {
    await open();
    await answer();
    await type('startTime', '10:00');

    await pick(practitionerSelect(), BRUNO.displayName);
    await confirmWith(es.dialogs.cancel);
    expect(text(practitionerSelect())).toContain(ALBA.displayName);
    expect(field('startTime').value).toBe('10:00');

    await pick(practitionerSelect(), BRUNO.displayName);
    await confirmWith(TEXTS.discardConfirm.confirm);
    expect(await answer([])).toBe('p-2');
    expect(text(practitionerSelect())).toContain(BRUNO.displayName);
    expect(field('startTime').value).toBe('');
  });

  it('says when there are no practitioners', async () => {
    await open([]);
    await loaded();
    expect(text(root())).toContain(TEXTS.noPractitioners);
    expect(root().querySelector('app-no-practitioners a')?.getAttribute('href')).toBe(
      '/configuracion/profesionales',
    );
    expect(form()).toBeNull();
  });

  it('offers to try again when the slots cannot be read', async () => {
    await open();
    (await request('GET', SCHEDULES)).flush(null, { status: 503, statusText: 'Unavailable' });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text(root())).toContain(TEXTS.loadError);
    });
    press(es.agendaSettings.retry);
    await answer();
    expect(rows()).toHaveLength(2);
    expect(text(root())).not.toContain(TEXTS.loadError);
  });
});
