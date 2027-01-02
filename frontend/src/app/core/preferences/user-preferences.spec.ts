import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ApplicationInitStatus, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslocoService } from '@jsverse/transloco';

import { ApiConfiguration } from '../../api/api-configuration';
import { PreferencesDetails } from '../../api/models/preferences-details';
import { ActiveClinic } from '../clinic/active-clinic';
import { RUNTIME_CONFIG_FILE, provideRuntimeConfig } from '../config/runtime-config';
import { UserPreferences, provideUserPreferences } from './user-preferences';

const API = 'https://api.dentasoft.test';
const PREFERENCES = `${API}/api/v1/clinic/preferences`;
const LANGUAGE = `${API}/api/v1/me/language`;

function details(agendaView: 'DAY' | 'WEEK', version: number | undefined = 0): PreferencesDetails {
  return {
    chosen: { agendaView },
    effective: { language: 'ES', agendaView },
    version,
  };
}

describe('UserPreferences', () => {
  let http: HttpTestingController;
  let clinicId: ReturnType<typeof signal<string | null>>;
  let language: ReturnType<typeof signal<'ES' | null>>;
  let activeLang: string;
  let setActiveLang: ReturnType<typeof vi.fn>;
  let reloadMe: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    clinicId = signal<string | null>(null);
    language = signal<'ES' | null>(null);
    // Started in another language, so applying Spanish is a visible change.
    activeLang = 'en';
    setActiveLang = vi.fn((lang: string) => (activeLang = lang));
    reloadMe = vi.fn(() => Promise.resolve());
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { id: clinicId, language, load: reloadMe } },
        {
          provide: TranslocoService,
          useValue: {
            getAvailableLangs: () => ['es', 'en'],
            getActiveLang: () => activeLang,
            setActiveLang,
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function create(): UserPreferences {
    const preferences = TestBed.inject(UserPreferences);
    TestBed.tick();
    return preferences;
  }

  it('applies the language of /api/v1/me at login, before any clinic is chosen', () => {
    language.set('ES');

    create();

    expect(setActiveLang).toHaveBeenCalledWith('es');
    http.expectNone(PREFERENCES);
  });

  it('applies the default language when the user has not chosen one', () => {
    create();

    expect(setActiveLang).toHaveBeenCalledWith('es');
  });

  it('reads the preferences of the active clinic, and again when the clinic changes', async () => {
    clinicId.set('a');
    const preferences = create();

    http.expectOne(PREFERENCES).flush(details('WEEK'));
    await vi.waitFor(() => expect(preferences.current()?.chosen?.agendaView).toBe('WEEK'));
    expect(setActiveLang).toHaveBeenCalledWith('es');

    clinicId.set('b');
    TestBed.tick();
    // Another clinic's preferences are never shown for this one.
    expect(preferences.current()).toBeNull();
    http.expectOne(PREFERENCES).flush(details('DAY'));
    await vi.waitFor(() => expect(preferences.current()?.chosen?.agendaView).toBe('DAY'));
  });

  it('ignores the answer for a clinic that is no longer the active one', async () => {
    clinicId.set('a');
    const preferences = create();
    const first = http.expectOne(PREFERENCES);

    clinicId.set('b');
    TestBed.tick();
    const second = http.expectOne(PREFERENCES);
    second.flush(details('DAY'));
    await vi.waitFor(() => expect(preferences.current()?.chosen?.agendaView).toBe('DAY'));
    first.flush(details('WEEK'));
    await Promise.resolve();

    expect(preferences.current()?.chosen?.agendaView).toBe('DAY');
  });

  it('keeps the defaults and says so when the preferences cannot be read', async () => {
    clinicId.set('a');
    const preferences = create();

    http.expectOne(PREFERENCES).flush(null, { status: 500, statusText: 'Error' });

    await vi.waitFor(() => expect(preferences.failed()).toBe(true));
    expect(preferences.current()).toBeNull();
  });

  it('a failure in the clinic left says nothing about the new one', async () => {
    clinicId.set('a');
    const preferences = create();
    http.expectOne(PREFERENCES).flush(null, { status: 500, statusText: 'Error' });
    await vi.waitFor(() => expect(preferences.failed()).toBe(true));

    clinicId.set('b');
    TestBed.tick();

    expect(preferences.failed()).toBe(false);
    http.expectOne(PREFERENCES).flush(details('DAY'));
  });

  it('hides the setup list and keeps what the backend answered', async () => {
    clinicId.set('a');
    const preferences = create();
    http.expectOne(PREFERENCES).flush({ ...details('DAY'), setupHidden: false });

    const hiding = preferences.hideSetup(true);
    const request = http.expectOne(`${PREFERENCES}/setup`);
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ hidden: true });
    request.flush({ ...details('DAY', 1), setupHidden: true });
    await hiding;

    expect(preferences.current()?.setupHidden).toBe(true);
    expect(preferences.current()?.version).toBe(1);
  });

  it('saves the choices and keeps what the backend answered', async () => {
    clinicId.set('a');
    const preferences = create();
    http.expectOne(PREFERENCES).flush(details('DAY', undefined));

    const saving = preferences.save({ agendaView: 'WEEK' });
    const request = http.expectOne((req) => req.method === 'PUT' && req.url === PREFERENCES);
    expect(request.request.body).toEqual({ agendaView: 'WEEK' });
    request.flush(details('WEEK', 0));
    await saving;

    expect(preferences.current()?.version).toBe(0);
  });

  it('sets the language for every clinic and reads /me and the preferences again', async () => {
    clinicId.set('a');
    const preferences = create();
    http.expectOne(PREFERENCES).flush(details('DAY'));

    const setting = preferences.setLanguage('ES');
    const request = http.expectOne((req) => req.method === 'PUT' && req.url === LANGUAGE);
    expect(request.request.body).toEqual({ language: 'ES' });
    request.flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(() => http.expectOne(PREFERENCES).flush(details('DAY')));
    await setting;

    expect(reloadMe).toHaveBeenCalled();
  });
});

describe('provideUserPreferences', () => {
  it('creates the preferences at start, once config.json has been read', async () => {
    const create = vi.fn(() => ({}));
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRuntimeConfig(),
        provideUserPreferences(),
        { provide: UserPreferences, useFactory: create },
      ],
    });
    // Injecting anything runs the app initializers, as bootstrapApplication does.
    const status = TestBed.inject(ApplicationInitStatus);
    // The API client behind the preferences takes its URL from config.json: not before it.
    expect(create).not.toHaveBeenCalled();

    TestBed.inject(HttpTestingController).expectOne(RUNTIME_CONFIG_FILE).flush({
      apiUrl: 'https://api.dentasoft.test',
      authUrl: 'https://auth.dentasoft.test',
      storageUrl: 'https://s3.dentasoft.test',
    });
    await status.donePromise;

    expect(create).toHaveBeenCalledTimes(1);
  });

  it('does not start the app without config.json', async () => {
    const create = vi.fn(() => ({}));
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRuntimeConfig(),
        provideUserPreferences(),
        { provide: UserPreferences, useFactory: create },
      ],
    });
    const status = TestBed.inject(ApplicationInitStatus);

    TestBed.inject(HttpTestingController)
      .expectOne(RUNTIME_CONFIG_FILE)
      .flush('missing', { status: 404, statusText: 'Not Found' });

    await expect(status.donePromise).rejects.toBeDefined();
    expect(create).not.toHaveBeenCalled();
  });
});
