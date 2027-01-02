import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { TestbedHarnessEnvironment } from '@angular/cdk/testing/testbed';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { MatSelectHarness } from '@angular/material/select/testing';
import { Router } from '@angular/router';

import { expectCorrected, expectRefused, expectUnchanged } from '../../../testing/form-actions';
import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ClinicConfigurationDetails } from '../../api/models/clinic-configuration-details';
import { LocationDetails } from '../../api/models/location-details';
import { SettingsDetails } from '../../api/models/settings-details';
import { Slot } from '../../api/models/slot';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { ConfigurationSections, SectionAccess } from '../configuration/configuration-sections';
import { ClinicHome } from './clinic-home';

const API = 'https://api.dentasoft.test';
const CLINIC = `${API}/api/v1/clinic`;
const SETTINGS = `${API}/api/v1/clinic/settings`;
const HOURS = `${API}/api/v1/clinic/hours-of-operation`;
const LOCATIONS = `${API}/api/v1/clinic/locations`;
const LOGO = `${API}/api/v1/clinic/logo`;

const DETAILS: ClinicConfigurationDetails = {
  id: 'c-1',
  name: 'Clínica Prueba Norte',
  legalName: 'Clínica Prueba Norte S.L.',
  taxId: 'B00000000',
  timezone: 'Europe/Madrid',
  locale: 'es-ES',
  version: 2,
};
const OPTIONS: SettingsDetails = {
  defaultAppointmentMinutes: 30,
  contactEmail: 'recepcion@clinica-norte.test',
  contactPhone: '+34 910 000 000',
  retentionYears: 15,
  minimumRetentionYears: 5,
  effectiveRetentionYears: 15,
  defaultAgendaView: 'DAY',
  version: 1,
};
/** Monday morning and afternoon, sent by the backend out of order, and Tuesday morning. */
const WEEK: Slot[] = [
  { dayOfWeek: 'MONDAY', openingTime: '16:00:00', closingTime: '20:00:00' },
  { dayOfWeek: 'MONDAY', openingTime: '09:00:00', closingTime: '14:00:00' },
  { dayOfWeek: 'TUESDAY', openingTime: '09:00:00', closingTime: '14:00:00' },
];
const ROOM_1: LocationDetails = {
  id: 'l-1',
  name: 'Gabinete 1',
  color: '#1E88E5',
  status: 'ACTIVE',
  version: 0,
};
const ROOM_2: LocationDetails = { id: 'l-2', name: 'Gabinete 2', status: 'ACTIVE', version: 3 };

/** The zones of the browser in these tests, out of order. */
const ZONES = ['Europe/Madrid', 'America/New_York', 'Atlantic/Canary'];

function page<T>(content: T[], number = 0, totalElements = content.length, size = 20) {
  return {
    content,
    page: { number, size, totalElements, totalPages: Math.ceil(totalElements / size) },
  };
}

function problem(status: number, title: string, detail: string, errors?: object[]) {
  return [
    { title, detail, errors },
    { status, statusText: 'Error' },
  ] as const;
}

describe('ClinicHome', () => {
  let fixture: ComponentFixture<ClinicHome>;
  let http: HttpTestingController;
  let access: SectionAccess;
  let reloadPreferences: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    access = 'EDIT';
    reloadPreferences = vi.fn(() => Promise.resolve());
    vi.spyOn(Intl, 'supportedValuesOf').mockReturnValue(ZONES);
    TestBed.configureTestingModule({
      imports: [ClinicHome, MatIconTestingModule, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        UnsavedChanges,
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: UserPreferences, useValue: { reload: reloadPreferences } },
        { provide: ConfigurationSections, useValue: { accessTo: () => access } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
    vi.restoreAllMocks();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  async function settle(): Promise<void> {
    await fixture.whenStable();
  }

  function matching(method: string, url: string): TestRequest[] {
    return http.match((req) => req.method === method && req.url === url);
  }

  async function expectRequest(method: string, url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = matching(method, url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  /** Renders the section with each block's data. */
  async function show(
    rooms: LocationDetails[] = [ROOM_1, ROOM_2],
    options: SettingsDetails = OPTIONS,
  ): Promise<void> {
    fixture = TestBed.createComponent(ClinicHome);
    fixture.detectChanges();
    (await expectRequest('GET', CLINIC)).flush(DETAILS);
    (await expectRequest('GET', LOGO)).flush({});
    (await expectRequest('GET', SETTINGS)).flush(options);
    (await expectRequest('GET', HOURS)).flush(WEEK);
    (await expectRequest('GET', LOCATIONS)).flush(page(rooms));
    await vi.waitFor(async () => {
      await settle();
      expect(loadingNotices()).toEqual([]);
    });
  }

  /** What the loading notices say right now: empty ones say nothing. */
  function loadingNotices(): string[] {
    return [...root().querySelectorAll('.alert--info')]
      .map((notice) => notice.textContent?.trim() ?? '')
      .filter((text) => text !== '');
  }

  function block(selector: string): HTMLElement {
    return root().querySelector(selector) as HTMLElement;
  }

  const data = () => block('app-clinic-data-form');
  const settingsBlock = () => block('app-clinic-settings-form');
  const hours = () => block('app-opening-hours-form');
  const rooms = () => block('app-clinic-locations');

  function field(scope: HTMLElement, name: string): HTMLInputElement {
    return scope.querySelector(`[formcontrolname="${name}"]`) as HTMLInputElement;
  }

  async function type(input: HTMLInputElement, value: string): Promise<void> {
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    await settle();
  }

  function button(scope: ParentNode, text: string): HTMLButtonElement | undefined {
    return [...scope.querySelectorAll('button')].find(
      (candidate) => candidate.textContent?.trim() === text,
    );
  }

  function click(scope: ParentNode, text: string): void {
    const found = button(scope, text);
    if (!found) {
      throw new Error(`No button ${text}`);
    }
    found.click();
  }

  async function save(scope: HTMLElement): Promise<void> {
    (scope.querySelector('.form-actions__save') as HTMLButtonElement).click();
    await settle();
  }

  async function discard(scope: HTMLElement): Promise<void> {
    (scope.querySelector('.form-actions__discard') as HTMLButtonElement).click();
    await settle();
  }

  /** The confirmation a block shows after saving; empty until it has something to confirm. */
  function confirmation(scope: HTMLElement): string {
    return scope.querySelector('.alert--success')?.textContent?.trim() ?? '';
  }

  /** The blocks of the page that have changes neither saved nor discarded. */
  function unsaved(): boolean {
    return TestBed.inject(UnsavedChanges).pending();
  }

  function errorsOf(scope: HTMLElement): string {
    return [...scope.querySelectorAll('mat-error, .clinic-block__error')]
      .map((error) => error.textContent?.trim())
      .join(' | ');
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found as HTMLButtonElement;
  }

  function row(id: string): HTMLElement {
    return rooms().querySelector(`[data-location="${id}"]`) as HTMLElement;
  }

  describe('clinic data', () => {
    it('edits the name and shows the fiscal data without a field for them', async () => {
      await show();

      expect(field(data(), 'name').value).toBe('Clínica Prueba Norte');
      const fiscal = data().querySelector('app-detail-grid') as HTMLElement;
      expect(fiscal.textContent).toContain('Clínica Prueba Norte S.L.');
      expect(fiscal.textContent).toContain('B00000000');
      expect(data().textContent).toContain(es.clinic.data.fiscalHint);
      expect(field(data(), 'legalName')).toBeNull();
      expect(field(data(), 'taxId')).toBeNull();
      expect(data().querySelectorAll('input').length).toBe(2);
    });

    it('saves the name and time zone with the version it read', async () => {
      await show();
      const renamed = vi.spyOn(TestBed.inject(ActiveClinic), 'renamed');
      // The notice is in the page, empty, so that a screen reader announces it once it has text.
      expect(data().querySelector('.alert--success')?.getAttribute('role')).toBe('status');
      expect(confirmation(data())).toBe('');

      await type(field(data(), 'name'), '  Clínica Prueba Centro ');
      await save(data());
      const request = await expectRequest('PUT', CLINIC);

      expect(request.request.body).toEqual({
        name: 'Clínica Prueba Centro',
        timezone: 'Europe/Madrid',
        version: 2,
      });
      request.flush({ ...DETAILS, name: 'Clínica Prueba Centro', version: 3 });
      await vi.waitFor(async () => {
        await settle();
        expect(confirmation(data())).toBe(es.clinic.data.saved);
      });
      expect(field(data(), 'name').value).toBe('Clínica Prueba Centro');
      // The header shows the new name at once.
      expect(renamed).toHaveBeenCalledWith('c-1', 'Clínica Prueba Centro');
    });

    it('offers the zones of the browser, filtered as the user types', async () => {
      await show();
      const zone = field(data(), 'timezone');

      zone.dispatchEvent(new Event('focusin'));
      await type(zone, 'new york');
      let shown: string[] = [];
      await vi.waitFor(() => {
        shown = [...document.querySelectorAll('mat-option')].map((o) => o.textContent!.trim());
        expect(shown.length).toBeGreaterThan(0);
      });

      expect(Intl.supportedValuesOf).toHaveBeenCalledWith('timeZone');
      expect(shown).toEqual(['America/New_York']);
    });

    it('sends the zone chosen from the list', async () => {
      await show();
      const zone = field(data(), 'timezone');

      zone.dispatchEvent(new Event('focusin'));
      await type(zone, 'canary');
      let option: HTMLElement | undefined;
      await vi.waitFor(() => {
        option = [...document.querySelectorAll<HTMLElement>('mat-option')].find(
          (o) => o.textContent?.trim() === 'Atlantic/Canary',
        );
        expect(option).toBeTruthy();
      });
      option!.click();
      await settle();
      await save(data());
      const request = await expectRequest('PUT', CLINIC);

      expect(request.request.body.timezone).toBe('Atlantic/Canary');
      request.flush({ ...DETAILS, timezone: 'Atlantic/Canary', version: 3 });
    });

    it('refuses a zone that is not in the list without sending anything', async () => {
      await show();

      await type(field(data(), 'timezone'), 'Mars/Olympus');

      await expectRefused(data(), settle);
      expect(matching('PUT', CLINIC)).toEqual([]);
      expect(errorsOf(data())).toContain(es.clinic.errors.timeZone);
    });

    it('keeps the clinic zone even if this browser does not list it', async () => {
      vi.mocked(Intl.supportedValuesOf).mockReturnValue(['America/New_York']);
      await show();

      await type(field(data(), 'name'), 'Clínica Prueba Sur');
      await save(data());
      const request = await expectRequest('PUT', CLINIC);

      expect(request.request.body.timezone).toBe('Europe/Madrid');
      request.flush(DETAILS);
    });

    it('puts the server validation messages on their fields', async () => {
      await show();

      await type(field(data(), 'name'), 'Clínica Prueba Centro');
      await save(data());
      (await expectRequest('PUT', CLINIC)).flush(
        ...problem(400, 'Datos no válidos', 'Revisa los campos.', [
          { field: 'name', message: 'el nombre no es válido' },
        ]),
      );
      await vi.waitFor(async () => {
        await settle();
        expect(errorsOf(data())).toContain('el nombre no es válido');
      });
      expect(data().querySelector('app-failure-message')?.textContent).toContain(es.forms.invalid);
    });

    it('shows a version conflict in the form', async () => {
      await show();

      await type(field(data(), 'name'), 'Clínica Prueba Centro');
      await save(data());
      (await expectRequest('PUT', CLINIC)).flush(
        ...problem(
          409,
          'Datos modificados por otra persona',
          'Alguien ha cambiado estos datos mientras los editabas.',
        ),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(data().querySelector('form app-failure-message')?.textContent).toContain(
          'Datos modificados por otra persona',
        );
      });
    });

    it('refuses an empty name or one with control characters', async () => {
      await show();

      await type(field(data(), 'name'), 'Clínica\u0007');
      await save(data());
      expect(errorsOf(data())).toContain(es.clinic.errors.plainText);

      await type(field(data(), 'name'), '');
      await save(data());
      expect(errorsOf(data())).toContain(es.forms.errors.required);
      expect(matching('PUT', CLINIC)).toEqual([]);
    });
  });

  describe('settings', () => {
    it('saves the duration and the contact data with the version, keeping the retention period', async () => {
      await show();

      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '45');
      await type(field(settingsBlock(), 'contactPhone'), '');
      await save(settingsBlock());
      const request = await expectRequest('PUT', SETTINGS);

      // Without the retention period: the backend keeps the stored one (ADR 0029).
      expect(request.request.body).toEqual({
        defaultAppointmentMinutes: 45,
        defaultAgendaView: 'DAY',
        contactEmail: 'recepcion@clinica-norte.test',
        contactPhone: '',
        version: 1,
      });
      request.flush({ ...OPTIONS, defaultAppointmentMinutes: 45, contactPhone: undefined });
      await vi.waitFor(async () => {
        await settle();
        expect(confirmation(settingsBlock())).toBe(es.clinic.settings.saved);
      });
      expect(reloadPreferences).not.toHaveBeenCalled();
    });

    it('changes the default view of the agenda, and reads again what applies to the user', async () => {
      await show();

      const select = await TestbedHarnessEnvironment.loader(fixture).getHarness(
        MatSelectHarness.with({ selector: '[formcontrolname="defaultAgendaView"]' }),
      );
      expect(await select.getValueText()).toBe(es.agenda.views.DAY);
      await select.clickOptions({ text: es.agenda.views.DAY_ROOM });
      await save(settingsBlock());
      const request = await expectRequest('PUT', SETTINGS);
      expect(request.request.body).toMatchObject({ defaultAgendaView: 'DAY_ROOM', version: 1 });
      expect(reloadPreferences).not.toHaveBeenCalled();
      request.flush({ ...OPTIONS, defaultAgendaView: 'DAY_ROOM', version: 2 });

      await vi.waitFor(() => expect(reloadPreferences).toHaveBeenCalledOnce());
    });

    it('keeps the view the clinic had when only something else changes', async () => {
      await show(undefined, { ...OPTIONS, defaultAgendaView: 'WEEK' });

      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '45');
      await save(settingsBlock());
      const request = await expectRequest('PUT', SETTINGS);

      expect(request.request.body).toMatchObject({
        defaultAppointmentMinutes: 45,
        defaultAgendaView: 'WEEK',
      });
      request.flush({ ...OPTIONS, defaultAppointmentMinutes: 45, defaultAgendaView: 'WEEK' });
      await vi.waitFor(async () => {
        await settle();
        expect(confirmation(settingsBlock())).toBe(es.clinic.settings.saved);
      });
      expect(reloadPreferences).not.toHaveBeenCalled();
    });

    it('checks the duration, the email and the phone as the backend does', async () => {
      await show();

      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '481');
      await type(field(settingsBlock(), 'contactEmail'), 'recepcion');
      await type(field(settingsBlock(), 'contactPhone'), '910-000');
      await save(settingsBlock());

      expect(matching('PUT', SETTINGS)).toEqual([]);
      const errors = errorsOf(settingsBlock());
      expect(errors).toContain('Escribe un número entero de minutos entre 5 y 480.');
      expect(errors).toContain(es.forms.errors.email);
      expect(errors).toContain(es.clinic.errors.contactPhone);
    });
  });

  describe('opening hours', () => {
    it('shows each day with its slots in order, and the days without them as closed', async () => {
      await show();

      const monday = hours().querySelector('[data-day="MONDAY"]') as HTMLElement;
      const times = [...monday.querySelectorAll('input')].map((input) => input.value);
      expect(times).toEqual(['09:00', '14:00', '16:00', '20:00']);
      const sunday = hours().querySelector('[data-day="SUNDAY"]') as HTMLElement;
      expect(sunday.textContent).toContain(es.clinic.hours.closed);
    });

    it('adds a slot and saves the whole week, day by day', async () => {
      await show();

      const friday = hours().querySelector('[data-day="FRIDAY"]') as HTMLElement;
      click(friday, es.clinic.hours.addSlot);
      await settle();
      const [opening, closing] = [...friday.querySelectorAll('input')];
      expect(document.activeElement).toBe(opening);
      await type(opening, '10:00');
      await type(closing, '13:30');
      await save(hours());
      const request = await expectRequest('PUT', HOURS);

      expect(request.request.body).toEqual({
        slots: [
          { dayOfWeek: 'MONDAY', openingTime: '09:00', closingTime: '14:00' },
          { dayOfWeek: 'MONDAY', openingTime: '16:00', closingTime: '20:00' },
          { dayOfWeek: 'TUESDAY', openingTime: '09:00', closingTime: '14:00' },
          { dayOfWeek: 'FRIDAY', openingTime: '10:00', closingTime: '13:30' },
        ],
      });
      request.flush([
        ...WEEK,
        { dayOfWeek: 'FRIDAY', openingTime: '10:00:00', closingTime: '13:30:00' },
      ]);
      await vi.waitFor(async () => {
        await settle();
        expect(confirmation(hours())).toBe(es.clinic.hours.saved);
      });
    });

    it('goes to the opening hours from a link to them, and only then', async () => {
      await show();
      expect(document.activeElement).toBe(document.body);
      fixture.destroy();

      vi.spyOn(TestBed.inject(Router), 'url', 'get').mockReturnValue(
        '/configuracion/clinica#horario',
      );
      await show();
      expect(document.activeElement).toBe(hours().querySelector('h3'));
    });

    it('removes a slot, so the day may end up closed', async () => {
      await show();

      const tuesday = hours().querySelector('[data-day="TUESDAY"]') as HTMLElement;
      const remove = button(tuesday, es.clinic.hours.removeSlot);
      expect(remove?.getAttribute('aria-label')).toBe('Quitar: Martes, tramo 1');
      // On the row of the slot it removes.
      expect(remove?.parentElement?.querySelectorAll('input')).toHaveLength(2);
      click(tuesday, es.clinic.hours.removeSlot);
      await settle();
      expect(tuesday.textContent).toContain(es.clinic.hours.closed);
      expect(document.activeElement).toBe(button(tuesday, es.clinic.hours.addSlot));

      await save(hours());
      const request = await expectRequest('PUT', HOURS);
      expect(request.request.body.slots).toHaveLength(2);
      request.flush(WEEK.slice(0, 2));
    });

    it('refuses overlapping slots and a slot that closes before it opens', async () => {
      await show();

      const monday = hours().querySelector('[data-day="MONDAY"]') as HTMLElement;
      const inputs = [...monday.querySelectorAll('input')];
      await type(inputs[2], '13:00');
      const tuesday = hours().querySelector('[data-day="TUESDAY"]') as HTMLElement;
      await type(tuesday.querySelectorAll('input')[1], '08:00');

      await expectRefused(hours(), settle);
      // The first one on the screen, and both are marked with their reason.
      expect(document.activeElement).toBe(monday.querySelector('input'));
      expect(monday.querySelectorAll('[aria-invalid="true"]')).toHaveLength(4);
      expect(tuesday.querySelectorAll('[aria-invalid="true"]')).toHaveLength(2);
      expect(matching('PUT', HOURS)).toEqual([]);
      expect(monday.textContent).toContain(es.clinic.hours.errors.overlapping);
      expect(tuesday.textContent).toContain(es.clinic.hours.errors.closesBeforeOpening);
    });

    it('lets a slot open when the previous one closes', async () => {
      await show();

      const monday = hours().querySelector('[data-day="MONDAY"]') as HTMLElement;
      await type(monday.querySelectorAll('input')[2], '14:00');
      await save(hours());

      const request = await expectRequest('PUT', HOURS);
      expect(request.request.body.slots[1]).toEqual({
        dayOfWeek: 'MONDAY',
        openingTime: '14:00',
        closingTime: '20:00',
      });
      request.flush(WEEK);
    });

    it('shows why the backend refused the week', async () => {
      await show();

      await type(hours().querySelectorAll('input')[1], '13:00');
      await save(hours());
      (await expectRequest('PUT', HOURS)).flush(
        ...problem(400, 'Horario no válido', 'Los tramos de un mismo día no pueden solaparse.'),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(hours().querySelector('app-failure-message')?.textContent).toContain(
          'Horario no válido',
        );
      });
    });
  });

  describe('treatment rooms', () => {
    it('lists the active rooms, with their colour written out', async () => {
      await show();

      expect(row('l-1').textContent).toContain('Gabinete 1');
      expect(row('l-1').textContent).toContain('#1E88E5');
      expect(row('l-2').textContent).toContain(es.clinic.locations.list.noColor);
    });

    it('asks for the active ones first, in the backend order', async () => {
      fixture = TestBed.createComponent(ClinicHome);
      fixture.detectChanges();
      const request = await expectRequest('GET', LOCATIONS);

      expect(request.request.params.get('status')).toBe('ACTIVE');
      expect(request.request.params.has('sort')).toBe(false);
      request.flush(page([ROOM_1]));
      for (const url of [CLINIC, SETTINGS]) {
        (await expectRequest('GET', url)).flush(url === CLINIC ? DETAILS : OPTIONS);
      }
      (await expectRequest('GET', HOURS)).flush(WEEK);
      (await expectRequest('GET', LOGO)).flush({});
    });

    it('adds a room and reads the page again', async () => {
      await show();

      const form = rooms().querySelector('app-location-form') as HTMLElement;
      await type(field(form, 'name'), ' Gabinete 3 ');
      await type(field(form, 'color'), '#2a9d8f');
      await save(form);
      const request = await expectRequest('POST', LOCATIONS);

      expect(request.request.body).toEqual({ name: 'Gabinete 3', color: '#2A9D8F' });
      request.flush({ id: 'l-3', name: 'Gabinete 3', color: '#2A9D8F', status: 'ACTIVE' });
      (await expectRequest('GET', LOCATIONS)).flush(
        page([ROOM_1, ROOM_2, { ...ROOM_1, id: 'l-3', name: 'Gabinete 3' }]),
      );
      await vi.waitFor(async () => {
        await settle();
        expect(confirmation(rooms())).toBe('Gabinete 3 se ha añadido a los gabinetes.');
      });
      expect(field(form, 'name').value).toBe('');
    });

    it('adds a room with Enter, and leaves the empty form without errors', async () => {
      await show();

      const form = rooms().querySelector('app-location-form') as HTMLElement;
      await type(field(form, 'name'), 'Gabinete 3');
      form.querySelector('form')?.dispatchEvent(new Event('submit', { cancelable: true }));
      (await expectRequest('POST', LOCATIONS)).flush({
        id: 'l-3',
        name: 'Gabinete 3',
        color: '#1E88E5',
        status: 'ACTIVE',
      });
      (await expectRequest('GET', LOCATIONS)).flush(page([ROOM_1, ROOM_2]));

      await vi.waitFor(async () => {
        await settle();
        expect(field(form, 'name').value).toBe('');
      });
      expect(errorsOf(form)).toBe('');
      expect(field(form, 'name').getAttribute('aria-invalid')).not.toBe('true');
    });

    it('saves an edited room with Enter, and the new-room form shows no errors', async () => {
      await show();

      click(row('l-2'), es.clinic.locations.actions.edit);
      await settle();
      const form = rooms().querySelector('app-location-form') as HTMLElement;
      await type(field(form, 'name'), 'Gabinete Sur');
      form.querySelector('form')?.dispatchEvent(new Event('submit', { cancelable: true }));
      (await expectRequest('PUT', `${LOCATIONS}/l-2`)).flush({
        ...ROOM_2,
        name: 'Gabinete Sur',
        color: '#1E88E5',
        version: 4,
      });

      await vi.waitFor(async () => {
        await settle();
        expect(form.textContent).toContain(es.clinic.locations.form.newTitle);
      });
      expect(field(form, 'name').value).toBe('');
      expect(errorsOf(form)).toBe('');
    });

    it('shows a repeated name in the form', async () => {
      await show();

      const form = rooms().querySelector('app-location-form') as HTMLElement;
      await type(field(form, 'name'), 'gabinete 1');
      await save(form);
      (await expectRequest('POST', LOCATIONS)).flush(
        ...problem(
          409,
          'Nombre de gabinete repetido',
          'Ya hay otro gabinete activo con ese nombre en la clínica.',
        ),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(form.querySelector('app-failure-message')?.textContent).toContain(
          'Nombre de gabinete repetido',
        );
      });
      expect(field(form, 'name').value).toBe('gabinete 1');
    });

    it('edits a room with the version it read', async () => {
      await show();

      click(row('l-2'), es.clinic.locations.actions.edit);
      await settle();
      const form = rooms().querySelector('app-location-form') as HTMLElement;
      expect(form.textContent).toContain('Editar Gabinete 2');
      expect(document.activeElement).toBe(field(form, 'name'));
      await type(field(form, 'name'), 'Gabinete Sur');
      await save(form);
      const request = await expectRequest('PUT', `${LOCATIONS}/l-2`);

      expect(request.request.body).toEqual({ name: 'Gabinete Sur', color: '#1E88E5', version: 3 });
      request.flush({ ...ROOM_2, name: 'Gabinete Sur', color: '#1E88E5', version: 4 });
      await vi.waitFor(async () => {
        await settle();
        expect(row('l-2').textContent).toContain('Gabinete Sur');
      });
    });

    it('deactivates a room after confirming, and reactivates it', async () => {
      await show();

      click(row('l-1'), es.clinic.locations.actions.deactivate);
      const confirm = await dialogButton('.confirm-dialog__confirm');
      expect(document.querySelector('mat-dialog-content')?.textContent).toContain(
        'Gabinete 1 dejará de ofrecerse para citas nuevas.',
      );
      confirm.click();
      const deactivation = await expectRequest('POST', `${LOCATIONS}/l-1/deactivation`);
      expect(deactivation.request.body).toEqual({ version: 0 });
      deactivation.flush({ ...ROOM_1, status: 'INACTIVE', version: 1 });
      await vi.waitFor(async () => {
        await settle();
        expect(row('l-1').textContent).toContain(es.clinic.locations.status.INACTIVE);
      });

      click(row('l-1'), es.clinic.locations.actions.activate);
      const activation = await expectRequest('POST', `${LOCATIONS}/l-1/activation`);
      expect(activation.request.body).toEqual({ version: 1 });
      activation.flush({ ...ROOM_1, status: 'ACTIVE', version: 2 });
      await vi.waitFor(async () => {
        await settle();
        expect(confirmation(rooms())).toBe('Gabinete 1 vuelve a ofrecerse para citas nuevas.');
      });
    });

    it('keeps what the user typed when the room open in the form changes status', async () => {
      await show();

      click(row('l-1'), es.clinic.locations.actions.edit);
      await settle();
      const form = rooms().querySelector('app-location-form') as HTMLElement;
      await type(field(form, 'name'), 'Gabinete Norte');
      click(row('l-1'), es.clinic.locations.actions.deactivate);
      (await dialogButton('.confirm-dialog__confirm')).click();
      (await expectRequest('POST', `${LOCATIONS}/l-1/deactivation`)).flush({
        ...ROOM_1,
        status: 'INACTIVE',
        version: 1,
      });
      await vi.waitFor(async () => {
        await settle();
        expect(row('l-1').textContent).toContain(es.clinic.locations.status.INACTIVE);
      });

      expect(field(form, 'name').value).toBe('Gabinete Norte');
      await save(form);
      const request = await expectRequest('PUT', `${LOCATIONS}/l-1`);
      expect(request.request.body).toEqual({
        name: 'Gabinete Norte',
        color: '#1E88E5',
        version: 1,
      });
      request.flush({ ...ROOM_1, name: 'Gabinete Norte', status: 'INACTIVE', version: 2 });
    });

    it('sends nothing if the user cancels the deactivation', async () => {
      await show();

      click(row('l-1'), es.clinic.locations.actions.deactivate);
      (await dialogButton('.confirm-dialog__cancel')).click();
      await settle();

      expect(matching('POST', `${LOCATIONS}/l-1/deactivation`)).toEqual([]);
    });
  });

  describe('layout', () => {
    it('titles the section with an h2, each block with an h3 and the room form with an h4', async () => {
      await show();

      expect(root().querySelectorAll('h1')).toHaveLength(0);
      expect(root().querySelector('h2')?.textContent?.trim()).toBe(es.clinic.title);
      expect([...root().querySelectorAll('h3')].map((h) => h.textContent?.trim())).toEqual([
        es.clinic.data.title,
        es.clinic.logo.title,
        es.clinic.settings.title,
        es.clinic.hours.title,
        es.clinic.locations.title,
      ]);
      expect([...rooms().querySelectorAll('h4')].map((h) => h.textContent?.trim())).toEqual([
        es.clinic.locations.form.newTitle,
      ]);
      // Each one is a region named by its own title.
      for (const heading of root().querySelectorAll('h3, h4')) {
        expect(heading.closest('section')?.getAttribute('aria-labelledby')).toBe(heading.id);
      }
    });

    it('puts the fields in a form grid, sized by what they hold', async () => {
      await show();

      const size = (scope: HTMLElement, name: string) =>
        field(scope, name).closest('[data-span]')?.getAttribute('data-span');
      expect(field(data(), 'name').closest('app-form-grid')).not.toBeNull();
      expect(size(data(), 'name')).toBe('m');
      expect(size(data(), 'timezone')).toBe('m');
      // Its label is long: a small field would cut it.
      expect(size(settingsBlock(), 'defaultAppointmentMinutes')).toBe('m');
      expect(size(settingsBlock(), 'contactEmail')).toBe('m');
      expect(size(settingsBlock(), 'contactPhone')).toBe('m');

      // The two times and the button that removes the slot share a row of their own.
      const rows = [...hours().querySelectorAll('[data-day="MONDAY"] .clinic-hours__row')];
      expect(rows.map((row) => row.querySelectorAll('input[type="time"]').length)).toEqual([2, 2]);

      const form = rooms().querySelector('app-location-form') as HTMLElement;
      expect(size(form, 'name')).toBe('m');
      expect(form.querySelector('.clinic-block__color-field')?.getAttribute('data-span')).toBe('m');
    });

    it("draws no notice of its own: every live region is the design system's", async () => {
      await show();

      // Angular Material's own regions (a field's errors, the range of the paginator) are not
      // notices of the screen.
      const regions = [...root().querySelectorAll('[role="status"], [role="alert"]')].filter(
        (region) => !region.closest('mat-error, mat-paginator'),
      );
      expect(regions.length).toBeGreaterThan(0);
      for (const region of regions) {
        expect(
          region.closest('app-alert, app-empty-state, app-failure-message, app-form-actions'),
          region.outerHTML,
        ).not.toBeNull();
      }
      expect(root().querySelectorAll('mat-spinner')).toHaveLength(0);
    });

    it('says in a status that each block is loading', async () => {
      fixture = TestBed.createComponent(ClinicHome);
      fixture.detectChanges();
      await settle();

      expect(loadingNotices()).toEqual([
        es.clinic.data.loading,
        es.clinic.settings.loading,
        es.clinic.hours.loading,
        es.clinic.locations.list.loading,
      ]);
      expect(root().querySelector('.alert--info')?.getAttribute('role')).toBe('status');

      (await expectRequest('GET', CLINIC)).flush(DETAILS);
      (await expectRequest('GET', SETTINGS)).flush(OPTIONS);
      (await expectRequest('GET', HOURS)).flush(WEEK);
      (await expectRequest('GET', LOGO)).flush({});
      (await expectRequest('GET', LOCATIONS)).flush(page([ROOM_1]));
    });

    it("shows a block that is empty with the design system's empty state", async () => {
      await show([]);

      expect(rooms().querySelector('app-empty-state')?.textContent).toContain(
        es.clinic.locations.list.empty,
      );
    });
  });

  describe('saving only what changed and is valid', () => {
    it('only saves the clinic data with a valid change', async () => {
      await show();

      await expectUnchanged(data(), settle);
      await type(field(data(), 'name'), 'Clínica Prueba Centro');
      expectCorrected(data());
      await type(field(data(), 'name'), '');
      await expectRefused(data(), settle);
    });

    it('only saves the settings with a valid change', async () => {
      await show();

      await expectUnchanged(settingsBlock(), settle);
      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '45');
      expectCorrected(settingsBlock());
      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '481');
      await expectRefused(settingsBlock(), settle);
    });

    it('only saves the hours with a valid change', async () => {
      await show();

      await expectUnchanged(hours(), settle);
      const friday = hours().querySelector('[data-day="FRIDAY"]') as HTMLElement;
      click(friday, es.clinic.hours.addSlot);
      await settle();
      // A new slot has no times yet.
      await expectRefused(hours(), settle);
      const [opening, closing] = [...friday.querySelectorAll('input')];
      await type(opening, '10:00');
      await type(closing, '13:30');
      expectCorrected(hours());
    });

    it('only saves a room with a valid name, a new one or an edit', async () => {
      await show();
      const form = rooms().querySelector('app-location-form') as HTMLElement;

      await expectRefused(form, settle);
      await type(field(form, 'name'), 'Gabinete\u0007');
      await expectRefused(form, settle);
      await type(field(form, 'name'), 'Gabinete 3');
      expectCorrected(form);
      await type(field(form, 'name'), '');
      await expectRefused(form, settle);
      expect(matching('POST', LOCATIONS)).toEqual([]);

      click(row('l-2'), es.clinic.locations.actions.edit);
      await settle();
      await expectUnchanged(form, settle);
      await type(field(form, 'name'), '   ');
      await expectRefused(form, settle);
      await type(field(form, 'name'), 'Gabinete Sur');
      expectCorrected(form);
    });
  });

  describe('changes not saved yet', () => {
    it('counts the clinic data as unsaved while edited, and not once saved or discarded', async () => {
      await show();
      expect(unsaved()).toBe(false);

      await type(field(data(), 'name'), 'Clínica Prueba Centro');
      expect(unsaved()).toBe(true);
      await discard(data());
      expect(unsaved()).toBe(false);
      expect(field(data(), 'name').value).toBe('Clínica Prueba Norte');

      await type(field(data(), 'name'), 'Clínica Prueba Centro');
      expect(unsaved()).toBe(true);
      await save(data());
      (await expectRequest('PUT', CLINIC)).flush({ ...DETAILS, name: 'Clínica Prueba Centro' });
      await vi.waitFor(() => expect(unsaved()).toBe(false));
    });

    it('counts the settings as unsaved while edited, and not once saved or discarded', async () => {
      await show();
      expect(unsaved()).toBe(false);

      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '45');
      expect(unsaved()).toBe(true);
      await discard(settingsBlock());
      expect(unsaved()).toBe(false);
      expect(field(settingsBlock(), 'defaultAppointmentMinutes').value).toBe('30');

      await type(field(settingsBlock(), 'defaultAppointmentMinutes'), '45');
      expect(unsaved()).toBe(true);
      await save(settingsBlock());
      (await expectRequest('PUT', SETTINGS)).flush({ ...OPTIONS, defaultAppointmentMinutes: 45 });
      await vi.waitFor(() => expect(unsaved()).toBe(false));
    });

    it('counts the hours as unsaved while edited, and not once saved or discarded', async () => {
      await show();
      expect(unsaved()).toBe(false);

      const tuesday = hours().querySelector('[data-day="TUESDAY"]') as HTMLElement;
      click(tuesday, es.clinic.hours.removeSlot);
      await settle();
      expect(unsaved()).toBe(true);
      await discard(hours());
      expect(unsaved()).toBe(false);
      expect(tuesday.querySelectorAll('input')).toHaveLength(2);

      click(tuesday, es.clinic.hours.removeSlot);
      await settle();
      expect(unsaved()).toBe(true);
      await save(hours());
      (await expectRequest('PUT', HOURS)).flush(WEEK.slice(0, 2));
      await vi.waitFor(() => expect(unsaved()).toBe(false));
    });

    it('counts a room as unsaved while typed, and not once added', async () => {
      await show();
      const form = rooms().querySelector('app-location-form') as HTMLElement;
      expect(unsaved()).toBe(false);

      await type(field(form, 'name'), 'Gabinete 3');
      expect(unsaved()).toBe(true);
      await discard(form);
      expect(unsaved()).toBe(false);
      expect(field(form, 'name').value).toBe('');

      await type(field(form, 'name'), 'Gabinete 3');
      expect(unsaved()).toBe(true);
      await save(form);
      (await expectRequest('POST', LOCATIONS)).flush({
        id: 'l-3',
        name: 'Gabinete 3',
        color: '#1E88E5',
        status: 'ACTIVE',
      });
      (await expectRequest('GET', LOCATIONS)).flush(page([ROOM_1, ROOM_2]));
      await vi.waitFor(() => expect(unsaved()).toBe(false));
    });

    it('counts a room as unsaved while edited, and not once saved or the edit is cancelled', async () => {
      await show();
      const form = rooms().querySelector('app-location-form') as HTMLElement;

      click(row('l-2'), es.clinic.locations.actions.edit);
      await settle();
      expect(unsaved()).toBe(false);
      await type(field(form, 'name'), 'Gabinete Sur');
      expect(unsaved()).toBe(true);
      click(form, es.clinic.locations.form.cancelEdit);
      await settle();
      expect(unsaved()).toBe(false);

      click(row('l-2'), es.clinic.locations.actions.edit);
      await settle();
      await type(field(form, 'name'), 'Gabinete Sur');
      expect(unsaved()).toBe(true);
      await discard(form);
      expect(unsaved()).toBe(false);
      expect(field(form, 'name').value).toBe('Gabinete 2');

      await type(field(form, 'name'), 'Gabinete Sur');
      await save(form);
      (await expectRequest('PUT', `${LOCATIONS}/l-2`)).flush({
        ...ROOM_2,
        name: 'Gabinete Sur',
        color: '#1E88E5',
        version: 4,
      });
      await vi.waitFor(() => expect(unsaved()).toBe(false));
    });

    it('stops counting the blocks of a page that is left', async () => {
      await show();
      await type(field(data(), 'name'), 'Clínica Prueba Centro');
      expect(unsaved()).toBe(true);

      fixture.destroy();

      expect(unsaved()).toBe(false);
    });
  });

  describe('for the roles that only see the section', () => {
    beforeEach(() => {
      access = 'VIEW';
    });

    it('shows every block as text, with no field and no action', async () => {
      await show();

      expect(
        root().querySelectorAll('form, input, app-form-actions, app-location-form'),
      ).toHaveLength(0);
      // The values are read-only data of the layout system, not hand-made lists.
      expect(data().querySelectorAll('app-detail-grid dl > div[app-detail-item]')).toHaveLength(4);
      expect(
        settingsBlock().querySelectorAll('app-detail-grid dl > div[app-detail-item]'),
      ).toHaveLength(4);
      expect(settingsBlock().textContent).toContain(es.agenda.views.DAY);
      expect(root().querySelectorAll('dl')).toHaveLength(2);
      expect(data().textContent).toContain('Clínica Prueba Norte S.L.');
      expect(data().textContent).toContain('Europe/Madrid');
      expect(settingsBlock().textContent).toContain('30 minutos');
      expect(settingsBlock().textContent).toContain('+34 910 000 000');
      const monday = [...hours().querySelectorAll('tr')].find((tr) =>
        tr.textContent?.includes(es.clinic.hours.days.MONDAY),
      ) as HTMLElement;
      expect([...monday.querySelectorAll('li')].map((li) => li.textContent?.trim())).toEqual([
        'de 09:00 a 14:00',
        'de 16:00 a 20:00',
      ]);
      expect(hours().textContent).toContain(es.clinic.hours.closed);
      expect(row('l-1').textContent).toContain('Gabinete 1');
      expect(button(rooms(), es.clinic.locations.actions.edit)).toBeUndefined();
      expect(button(rooms(), es.clinic.locations.actions.deactivate)).toBeUndefined();
      expect(root().textContent).toContain(es.clinic.introViewOnly);
    });

    it('writes «not given» for the contact data the clinic left empty', async () => {
      fixture = TestBed.createComponent(ClinicHome);
      fixture.detectChanges();
      (await expectRequest('GET', CLINIC)).flush(DETAILS);
      (await expectRequest('GET', SETTINGS)).flush({ defaultAppointmentMinutes: 30, version: 0 });
      (await expectRequest('GET', HOURS)).flush([]);
      (await expectRequest('GET', LOGO)).flush({});
      (await expectRequest('GET', LOCATIONS)).flush(page([]));
      await vi.waitFor(async () => {
        await settle();
        expect(settingsBlock().textContent).toContain(es.clinic.notGiven);
        expect(rooms().textContent).toContain(es.clinic.locations.list.empty);
      });
    });
  });

  describe('from a link to one of its blocks', () => {
    /** Opens the screen with that address and answers everything it asks for. */
    async function openAt(address: string): Promise<HTMLElement> {
      vi.spyOn(TestBed.inject(Router), 'url', 'get').mockReturnValue(address);
      fixture = TestBed.createComponent(ClinicHome);
      // In the page, as the focus only goes to what is there.
      document.body.append(root());
      fixture.detectChanges();
      (await expectRequest('GET', CLINIC)).flush(DETAILS);
      (await expectRequest('GET', SETTINGS)).flush(OPTIONS);
      (await expectRequest('GET', HOURS)).flush(WEEK);
      (await expectRequest('GET', LOGO)).flush({});
      (await expectRequest('GET', LOCATIONS)).flush(page([ROOM_1]));
      await vi.waitFor(async () => {
        await settle();
        expect(row('l-1')).toBeTruthy();
      });
      await settle();
      return document.activeElement as HTMLElement;
    }

    afterEach(() => {
      root().remove();
      vi.restoreAllMocks();
    });

    it.each([
      ['horario', es.clinic.hours.title],
      ['gabinetes', es.clinic.locations.title],
    ])('goes to the title of #%s', async (fragment, title) => {
      const focused = await openAt(`/configuracion/clinica#${fragment}`);

      expect(focused.tagName).toBe('H3');
      expect(focused.textContent?.trim()).toBe(title);
    });

    it('stays at the top without one', async () => {
      expect(await openAt('/configuracion/clinica')).toBe(document.body);
    });
  });

  it('keeps the other blocks usable when one fails to load', async () => {
    fixture = TestBed.createComponent(ClinicHome);
    fixture.detectChanges();
    (await expectRequest('GET', CLINIC)).flush(null, { status: 500, statusText: 'Error' });
    (await expectRequest('GET', SETTINGS)).flush(OPTIONS);
    (await expectRequest('GET', HOURS)).flush(WEEK);
    (await expectRequest('GET', LOGO)).flush({});
    (await expectRequest('GET', LOCATIONS)).flush(page([ROOM_1]));
    await vi.waitFor(async () => {
      await settle();
      expect(data().querySelector('.alert--error')?.textContent).toContain(
        es.clinic.data.loadError,
      );
    });
    const failed = data().querySelector('.alert--error') as HTMLElement;
    expect(failed.getAttribute('role')).toBe('alert');
    expect(button(failed, es.clinic.retry)).toBeTruthy();
    expect(field(settingsBlock(), 'defaultAppointmentMinutes').value).toBe('30');

    click(data(), es.clinic.retry);
    (await expectRequest('GET', CLINIC)).flush(DETAILS);
    await vi.waitFor(async () => {
      await settle();
      expect(field(data(), 'name')?.value).toBe('Clínica Prueba Norte');
    });
  });
});
