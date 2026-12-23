import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { TestbedHarnessEnvironment } from '@angular/cdk/testing/testbed';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatSelectHarness } from '@angular/material/select/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PreferencesDetails } from '../../api/models/preferences-details';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { PreferencesHome } from './preferences-home';

const API = 'https://api.dentasoft.test';
const PREFERENCES = `${API}/api/v1/clinic/preferences`;
const PRACTITIONERS = `${API}/api/v1/clinic/practitioner-roles`;
const LOCATIONS = `${API}/api/v1/clinic/locations`;
const OWN_COLOR = `${API}/api/v1/clinic/practitioner-roles/me/agenda-color`;

const NOTHING_CHOSEN: PreferencesDetails = {
  chosen: {},
  effective: { language: 'ES', agendaView: 'DAY' },
};

function page<T>(content: T[]) {
  return { content, page: { number: 0, size: 100, totalElements: content.length, totalPages: 1 } };
}

describe('PreferencesHome', () => {
  let fixture: ComponentFixture<PreferencesHome>;
  let http: HttpTestingController;
  let roles: ReturnType<typeof signal<readonly ClinicRole[]>>;

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    TestBed.configureTestingModule({
      imports: [PreferencesHome, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        UnsavedChanges,
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        {
          provide: ActiveClinic,
          useValue: {
            id: signal('clinic-a'),
            roles,
            language: signal(null),
            load: () => Promise.resolve(),
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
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

  /** Renders the screen with the preferences and the active practitioners and rooms. */
  async function show(preferences: PreferencesDetails = NOTHING_CHOSEN): Promise<void> {
    fixture = TestBed.createComponent(PreferencesHome);
    fixture.detectChanges();
    (await expectRequest('GET', PREFERENCES)).flush(preferences);
    (await expectRequest('GET', PRACTITIONERS)).flush(
      page([{ id: 'p-1', displayName: 'Dra. Marta López', status: 'ACTIVE' }]),
    );
    (await expectRequest('GET', LOCATIONS)).flush(
      page([{ id: 'l-1', name: 'Gabinete 1', status: 'ACTIVE' }]),
    );
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('form')).not.toBeNull();
    });
  }

  /** Opens the select and closes it, and returns its options. */
  async function optionsOf(control: string): Promise<string[]> {
    const select = await TestbedHarnessEnvironment.loader(fixture).getHarness(
      MatSelectHarness.with({ selector: `[formcontrolname="${control}"]` }),
    );
    await select.open();
    const texts = await Promise.all((await select.getOptions()).map((option) => option.getText()));
    await select.close();
    return texts;
  }

  it('is a section of the settings page: its title, the choices in the form grid and an empty notice', async () => {
    await show();

    expect(root().querySelector('h1')).toBeNull();
    expect(root().querySelector('h2')?.textContent?.trim()).toBe(es.preferences.title);
    const fields = [...root().querySelectorAll('app-form-grid mat-form-field')];
    expect(fields.map((field) => field.getAttribute('data-span'))).toEqual([
      'm',
      'm',
      'm',
      'm',
      'm',
    ]);
    const notice = root().querySelector('form app-alert [role="status"]');
    expect(notice?.matches(':empty')).toBe(true);
    expect(root().querySelector('form app-action-bar .form-actions__save')).not.toBeNull();
  });

  it('shows the language, but it cannot be changed while only Spanish exists', async () => {
    await show();

    const language = root().querySelector('mat-select[formcontrolname="language"]');
    expect(language?.getAttribute('aria-disabled')).toBe('true');
    expect(language?.textContent).toContain(es.preferences.languages.ES);
    expect(root().textContent).toContain(es.preferences.onlySpanish);
  });

  it('asks only for the active practitioners and rooms', async () => {
    fixture = TestBed.createComponent(PreferencesHome);
    fixture.detectChanges();
    const practitioners = await expectRequest('GET', PRACTITIONERS);
    const locations = await expectRequest('GET', LOCATIONS);

    expect(practitioners.request.params.get('status')).toBe('ACTIVE');
    expect(locations.request.params.get('status')).toBe('ACTIVE');
    (await expectRequest('GET', PREFERENCES)).flush(NOTHING_CHOSEN);
    practitioners.flush(page([]));
    locations.flush(page([]));
    await fixture.whenStable();
  });

  it('offers the three views of the agenda and what its colours follow', async () => {
    await show();

    expect(await optionsOf('agendaView')).toEqual([
      es.preferences.byDefault,
      es.agenda.views.DAY,
      es.agenda.views.DAY_ROOM,
      es.agenda.views.WEEK,
    ]);
    expect(await optionsOf('agendaColorBy')).toEqual([
      es.preferences.byDefault,
      es.agenda.colorBy.PRACTITIONER,
      es.agenda.colorBy.STATUS,
    ]);
  });

  it('saves the choices with the version it read', async () => {
    await show({ ...NOTHING_CHOSEN, chosen: { agendaView: 'DAY' }, version: 2 });
    const component = fixture.componentInstance as unknown as {
      form: PreferencesHome['form'];
      save(): Promise<void>;
    };
    component.form.patchValue({
      agendaView: 'WEEK',
      agendaColorBy: 'STATUS',
      defaultPractitionerId: 'p-1',
      defaultLocationId: 'l-1',
    });
    component.form.markAsDirty();
    const changes = TestBed.inject(UnsavedChanges);
    expect(changes.pending()).toBe(true);

    const saving = component.save();
    const request = await expectRequest('PUT', PREFERENCES);

    expect(request.request.body).toEqual({
      agendaView: 'WEEK',
      agendaColorBy: 'STATUS',
      defaultPractitionerId: 'p-1',
      defaultLocationId: 'l-1',
      version: 2,
    });
    request.flush({
      chosen: { agendaView: 'WEEK', defaultPractitionerId: 'p-1', defaultLocationId: 'l-1' },
      effective: {
        language: 'ES',
        agendaView: 'WEEK',
        defaultPractitionerId: 'p-1',
        defaultLocationId: 'l-1',
      },
      version: 3,
    });
    await saving;

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('form app-alert [role="status"]')?.textContent).toContain(
        es.preferences.saved,
      );
    });
    expect(changes.pending()).toBe(false);
  });

  it('shows what the user had chosen for the agenda, so saving something else keeps it', async () => {
    await show({
      chosen: { agendaView: 'DAY_ROOM', agendaColorBy: 'STATUS' },
      effective: { language: 'ES', agendaView: 'DAY_ROOM', agendaColorBy: 'STATUS' },
      version: 1,
    });

    const component = fixture.componentInstance as unknown as { form: PreferencesHome['form'] };
    expect(component.form.getRawValue()).toMatchObject({
      agendaView: 'DAY_ROOM',
      agendaColorBy: 'STATUS',
    });
  });

  it('says that a practitioner or room chosen before no longer counts once deactivated', async () => {
    await show({
      chosen: { defaultPractitionerId: 'p-gone', defaultLocationId: 'l-gone' },
      effective: { language: 'ES', agendaView: 'DAY' },
      version: 0,
    });

    expect(root().textContent).toContain(es.preferences.practitionerGone);
    expect(root().textContent).toContain(es.preferences.locationGone);
    const component = fixture.componentInstance as unknown as { form: PreferencesHome['form'] };
    expect(component.form.getRawValue().defaultPractitionerId).toBeNull();
    expect(component.form.getRawValue().defaultLocationId).toBeNull();
  });

  it('offers a dentist the colour of their own record, and changes only that', async () => {
    roles.set(['ODONTOLOGO']);
    await show();
    (await expectRequest('GET', OWN_COLOR)).flush({
      practitionerId: 'p-1',
      agendaColor: '#1E88E5',
      version: 4,
    });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('#own-agenda-color')).not.toBeNull();
    });
    const section = root().querySelector('app-own-agenda-color-form app-form-section');
    expect(section?.querySelector('h3')?.textContent?.trim()).toBe(es.preferences.ownColor.title);

    const input = root().querySelector<HTMLInputElement>('#own-agenda-color')!;
    input.value = '#43a047';
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    root()
      .querySelectorAll<HTMLButtonElement>('app-own-agenda-color-form .form-actions__save')[0]
      .click();
    const request = await expectRequest('PUT', OWN_COLOR);

    expect(request.request.body).toEqual({ agendaColor: '#43A047', version: 4 });
    request.flush({ practitionerId: 'p-1', agendaColor: '#43A047', version: 5 });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(section?.querySelector('app-alert [role="status"]')?.textContent).toContain(
        es.preferences.ownColor.saved,
      );
    });
    expect(TestBed.inject(UnsavedChanges).pending()).toBe(false);
  });

  it('tells a dentist without an active record of their own that there is no colour to change', async () => {
    roles.set(['ADMIN_CLINICA', 'HIGIENISTA']);
    await show();
    (await expectRequest('GET', OWN_COLOR)).flush(
      { title: 'No encontrado' },
      { status: 404, statusText: 'Not Found' },
    );

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).toContain(es.preferences.ownColor.noRecord);
    });
    expect(root().querySelector('#own-agenda-color')).toBeNull();
  });

  it('does not offer the colour to the other roles', async () => {
    await show();

    expect(root().textContent).not.toContain(es.preferences.ownColor.title);
    http.expectNone(OWN_COLOR);
  });
});
