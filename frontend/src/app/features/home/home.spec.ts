import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIcon } from '@angular/material/icon';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { Home } from './home';
import { SetupState, SetupStepId } from './setup-steps';

const API = 'https://api.dentasoft.test';
const SETUP = `${API}/api/v1/clinic/setup`;
const PREFERENCES = `${API}/api/v1/clinic/preferences`;
const HIDE = `${PREFERENCES}/setup`;
const A = 'clinic-a';
const B = 'clinic-b';
const STEPS: readonly SetupStepId[] = [
  'OPENING_HOURS',
  'ROOMS',
  'TEAM',
  'PRACTITIONERS',
  'SCHEDULES',
];
const texts = es.home.setup;
const shortcuts = es.home.shortcuts;

describe('Home', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<Home>;
  let clinicId: ReturnType<typeof signal<string | null>>;
  let roles: ReturnType<typeof signal<readonly ClinicRole[]>>;

  beforeEach(() => {
    clinicId = signal<string | null>(A);
    roles = signal<readonly ClinicRole[]>(['ADMIN_CLINICA']);
    TestBed.configureTestingModule({
      imports: [Home, translocoTesting(), MatIconTestingModule],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { id: clinicId, roles, language: signal(null) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    fixture.nativeElement.remove();
    http.verify();
  });

  const root = () => fixture.nativeElement as HTMLElement;
  const text = (element: Element | null | undefined) =>
    element?.textContent?.replace(/\s+/g, ' ').trim() ?? '';
  const list = () => root().querySelector('app-setup-list');
  const titles = () =>
    Array.from(root().querySelectorAll('.shortcut__title')).map((title) => text(title));
  const button = (name: string) =>
    Array.from(root().querySelectorAll('button')).find((one) => text(one) === name);

  function create(): void {
    fixture = TestBed.createComponent(Home);
    // In the page, as the focus only goes to what is there.
    document.body.append(fixture.nativeElement);
    TestBed.tick();
  }

  /** Lets what was answered reach the page. */
  async function settle(): Promise<void> {
    for (let turn = 0; turn < 5; turn++) {
      await Promise.resolve();
      await new Promise((resolve) => setTimeout(resolve));
      TestBed.tick();
    }
  }

  function preferences(setupHidden: boolean) {
    return { chosen: {}, effective: { language: 'ES' }, setupHidden, version: 0 };
  }

  const states = (...all: SetupState[]) =>
    STEPS.map((step, index) => ({ step, state: all[index] ?? all.at(-1) }));

  async function answerPreferences(setupHidden: boolean): Promise<void> {
    http.expectOne({ method: 'GET', url: PREFERENCES }).flush(preferences(setupHidden));
    await settle();
  }

  async function answer(request: TestRequest, ...all: SetupState[]): Promise<void> {
    request.flush(states(...all));
    await settle();
  }

  async function open(...all: SetupState[]): Promise<void> {
    create();
    await answerPreferences(false);
    await answer(http.expectOne(SETUP), ...all);
  }

  function fail(request: TestRequest): Promise<void> {
    request.flush(null, { status: 503, statusText: 'Service Unavailable' });
    return settle();
  }

  describe('the shortcuts', () => {
    const everything = [
      shortcuts.book.title,
      shortcuts.agenda.title,
      shortcuts.newPatient.title,
      shortcuts.patients.title,
      shortcuts.configuration.title,
    ];

    it.each<[ClinicRole, string[]]>([
      ['RECEPCION', everything],
      ['ODONTOLOGO', everything],
      ['HIGIENISTA', everything],
      ['FACTURACION', [shortcuts.patients.title, shortcuts.configuration.title]],
    ])('of %s are what the role can do, and nothing is asked', async (role, expected) => {
      roles.set([role]);
      create();
      // The preferences are read on entering the clinic, whatever the screen.
      expect(titles()).toEqual(expected);
      expect(root().querySelector('.home__show')).toBeNull();
      await answerPreferences(false);
      http.expectNone(SETUP);
      expect(titles()).toEqual(expected);
    });

    it('are pressed anywhere, lead to their screen and have an icon; booking stands out', async () => {
      await open('DONE');

      const links = Array.from(root().querySelectorAll<HTMLAnchorElement>('a.shortcut'));
      expect(links.map((link) => link.getAttribute('href'))).toEqual([
        '/agenda/nueva',
        '/agenda',
        '/pacientes/nuevo',
        '/pacientes',
        '/configuracion',
      ]);
      expect(
        fixture.debugElement
          .queryAll(By.css('a.shortcut mat-icon'))
          .map((icon) => (icon.injector.get(MatIcon) as MatIcon).svgIcon),
      ).toEqual(['add', 'calendar', 'person', 'patients', 'settings']);
      for (const link of links) {
        expect(link.querySelector('.shortcut__text')?.textContent).toBeTruthy();
      }
      expect(links.map((link) => link.classList.contains('shortcut--main'))).toEqual([
        true,
        false,
        false,
        false,
        false,
      ]);
    });
  });

  describe('the setup of the clinic', () => {
    it('shows neither the list nor the shortcuts until it knows', async () => {
      const nothingYet = () => {
        expect(text(root())).toContain(texts.loading);
        expect(list()).toBeNull();
        expect(titles()).toEqual([]);
      };
      create();
      nothingYet();
      await answerPreferences(false);
      nothingYet();

      await answer(http.expectOne(SETUP), 'DONE');

      expect(list()).toBeNull();
      expect(titles()).toHaveLength(5);
      expect(text(root())).not.toContain(texts.loading);
      // Nobody asked: nothing to say about it.
      expect(text(root())).not.toContain(texts.allDone);
    });

    it('lists every step with where it is done', async () => {
      await open('PENDING');

      expect(titles()).toEqual([]);
      expect(text(list()?.querySelector('h2'))).toBe(texts.title);
      expect(text(list())).toContain('0 de 5 hechos.');
      const links = Array.from(list()?.querySelectorAll('li a') ?? []);
      expect(links.map((link) => [text(link), link.getAttribute('href')])).toEqual([
        [texts.steps.OPENING_HOURS.action, '/configuracion/clinica#horario'],
        [texts.steps.ROOMS.action, '/configuracion/clinica#gabinetes'],
        [texts.steps.TEAM.action, '/configuracion/usuarios'],
        [texts.steps.PRACTITIONERS.action, '/configuracion/profesionales'],
        [texts.steps.SCHEDULES.action, '/configuracion/agenda'],
      ]);
      expect(links[1]?.getAttribute('aria-label')).toBe(
        `${texts.steps.ROOMS.action}: ${texts.steps.ROOMS.title}`,
      );
    });

    it.each<[string, SetupState[], SetupStepId]>([
      ['the first one', ['PENDING'], 'OPENING_HOURS'],
      ['past what is done', ['DONE', 'DONE', 'PENDING'], 'TEAM'],
      ['past what could not be checked', ['UNKNOWN', 'PENDING', 'DONE', 'PENDING'], 'ROOMS'],
      ['one undone before others done', ['PENDING', 'DONE'], 'OPENING_HOURS'],
    ])('highlights the first step pending: %s', async (_, all, expected) => {
      await open(...all);

      const current = list()?.querySelectorAll('[aria-current=step]');
      expect(current).toHaveLength(1);
      expect(current?.[0]?.getAttribute('data-step')).toBe(expected);
      const main = list()?.querySelectorAll('.mat-mdc-unelevated-button');
      expect(main).toHaveLength(1);
      expect(current?.[0]?.contains(main?.[0] ?? null)).toBe(true);
    });

    it('says what could not be checked, and still leads there', async () => {
      await open('DONE', 'UNKNOWN', 'PENDING');

      const step = list()?.querySelector('[data-step=ROOMS]');
      expect(text(step?.querySelector('.setup__state'))).toBe(texts.state.UNKNOWN);
      expect(text(step?.querySelector('a'))).toBe(texts.open);
      expect(text(list())).toContain('1 de 5 hechos.');
    });

    it('is asked again each time the page opens', async () => {
      await open('PENDING');
      fixture.nativeElement.remove();
      fixture.destroy();

      fixture = TestBed.createComponent(Home);
      document.body.append(fixture.nativeElement);
      TestBed.tick();
      await settle();
      await answer(http.expectOne(SETUP), 'DONE', 'PENDING');

      expect(text(list())).toContain('1 de 5 hechos.');
    });
  });

  describe('hiding the list', () => {
    it('leaves the shortcuts and goes to the button that undoes it', async () => {
      await open('PENDING');
      button(texts.hide)?.focus();

      button(texts.hide)?.click();
      await settle();
      const request = http.expectOne({ method: 'PUT', url: HIDE });
      expect(request.request.body).toEqual({ hidden: true });
      expect(list()).not.toBeNull();
      request.flush(preferences(true));
      await settle();

      expect(list()).toBeNull();
      expect(titles()).toHaveLength(5);
      expect(document.activeElement).toBe(button(texts.show));
    });

    it('asks nothing while it is hidden', async () => {
      create();
      await answerPreferences(true);

      http.expectNone(SETUP);
      expect(titles()).toHaveLength(5);
      expect(button(texts.show)).toBeTruthy();
    });

    it('is undone at once, with what is done now, and goes to the title of the list', async () => {
      create();
      await answerPreferences(true);

      button(texts.show)?.click();
      await settle();
      // The shortcuts stay until the list is ready: nothing in between.
      expect(titles()).toHaveLength(5);
      await answer(http.expectOne(SETUP), 'DONE', 'PENDING');
      expect(titles()).toHaveLength(5);
      const request = http.expectOne({ method: 'PUT', url: HIDE });
      expect(request.request.body).toEqual({ hidden: false });
      request.flush(preferences(false));
      await settle();

      expect(text(list())).toContain('1 de 5 hechos.');
      expect(titles()).toEqual([]);
      expect(text(document.activeElement)).toBe(texts.title);
    });

    it('says so when it is shown again and nothing is left', async () => {
      create();
      await answerPreferences(true);

      button(texts.show)?.click();
      await settle();
      await answer(http.expectOne(SETUP), 'DONE');
      http.expectOne({ method: 'PUT', url: HIDE }).flush(preferences(false));
      await settle();

      expect(text(root())).toContain(texts.allDone);
      expect(titles()).toHaveLength(5);
      expect(button(texts.show)).toBeUndefined();
      expect(text(document.activeElement)).toBe(shortcuts.title);
    });

    it('stays as it was when it cannot be saved', async () => {
      await open('PENDING');
      button(texts.hide)?.focus();

      button(texts.hide)?.click();
      await settle();
      await fail(http.expectOne({ method: 'PUT', url: HIDE }));

      expect(text(root())).toContain(texts.saveError);
      expect(list()).not.toBeNull();
      expect(document.activeElement).toBe(button(texts.hide));
      expect(button(texts.hide)?.getAttribute('aria-disabled')).not.toBe('true');
    });
  });

  describe('what cannot be read', () => {
    it('leaves the shortcuts with a notice, and is tried again', async () => {
      create();
      await answerPreferences(false);
      await fail(http.expectOne(SETUP));

      expect(text(root())).toContain(texts.unknown);
      expect(titles()).toHaveLength(5);
      button(texts.retry)?.focus();
      button(texts.retry)?.click();
      await settle();
      expect(titles()).toHaveLength(5);
      await answer(http.expectOne(SETUP), 'PENDING');

      expect(text(root())).not.toContain(texts.unknown);
      expect(text(document.activeElement)).toBe(texts.title);
    });

    it('does not say that all is done when a step could not be checked', async () => {
      await open('DONE', 'UNKNOWN', 'DONE');

      expect(list()).toBeNull();
      expect(text(root())).toContain(texts.unknown);

      button(texts.retry)?.focus();
      button(texts.retry)?.click();
      await settle();
      await answer(http.expectOne(SETUP), 'DONE', 'UNKNOWN', 'DONE');
      expect(document.activeElement).toBe(button(texts.retry));
    });

    it('may be the preferences: they are read again first', async () => {
      create();
      await fail(http.expectOne(PREFERENCES));
      http.expectNone(SETUP);
      expect(text(root())).toContain(texts.unknown);
      expect(titles()).toHaveLength(5);

      button(texts.retry)?.click();
      await settle();
      await answerPreferences(false);
      await answer(http.expectOne(SETUP), 'PENDING');

      expect(list()).not.toBeNull();
    });
  });

  describe('changing clinic', () => {
    it('throws away the late answer of the one left', async () => {
      create();
      await answerPreferences(false);
      const late = http.expectOne(SETUP);

      clinicId.set(B);
      await settle();
      await answerPreferences(false);
      const current = http.expectOne((request) => request.url === SETUP && !late.cancelled);
      await answer(late, 'PENDING');
      expect(list()).toBeNull();
      expect(text(root())).toContain(texts.loading);

      await answer(current, 'DONE');
      expect(titles()).toHaveLength(5);
    });

    it('never shows in one what is pending or failed in the other', async () => {
      await open('PENDING');
      clinicId.set(B);
      await settle();
      expect(list()).toBeNull();
      expect(text(root())).toContain(texts.loading);
      await fail(http.expectOne(PREFERENCES));
      expect(text(root())).toContain(texts.unknown);

      clinicId.set(A);
      await settle();
      expect(text(root())).not.toContain(texts.unknown);
      // What was read in A still holds while it is read again.
      await answerPreferences(false);
      await answer(http.expectOne(SETUP), 'DONE', 'PENDING');
      expect(text(list())).toContain('1 de 5 hechos.');
    });

    it('never shows the list of the new clinic for what was pressed in the one left', async () => {
      create();
      await answerPreferences(true);
      button(texts.show)?.click();
      await settle();
      const late = http.expectOne(SETUP);

      clinicId.set(B);
      await settle();
      await answerPreferences(true);
      await answer(late, 'PENDING');

      // It would be saved in B, the clinic the requests go to now.
      http.expectNone({ method: 'PUT', url: HIDE });
      expect(button(texts.show)).toBeTruthy();
    });

    it('hides the list only in the clinic where it was pressed', async () => {
      await open('PENDING');
      button(texts.hide)?.click();
      await settle();
      const request = http.expectOne({ method: 'PUT', url: HIDE });

      clinicId.set(B);
      await settle();
      await answerPreferences(false);
      await answer(http.expectOne(SETUP), 'PENDING');
      request.flush(preferences(true));
      await settle();

      expect(list()).not.toBeNull();
      expect(button(texts.show)).toBeUndefined();
    });
  });
});
