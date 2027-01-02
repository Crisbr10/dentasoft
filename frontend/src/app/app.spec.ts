import {
  HttpBackend,
  HttpErrorResponse,
  HttpEvent,
  HttpRequest,
  HttpResponse,
} from '@angular/common/http';
import { ApplicationInitStatus } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { Observable, map, of, timer } from 'rxjs';

import translations from '../assets/i18n/es.json';
import { App } from './app';
import { appConfig } from './app.config';
import { BROWSER_LOCATION } from './core/auth/oidc-config';
import { ACTIVE_CLINIC_KEY } from './core/clinic/active-clinic';
import { RUNTIME_CONFIG_FILE } from './core/config/runtime-config';

const APP = 'https://app.dentasoft.test';
const API = 'https://api.dentasoft.test';
const CLINIC_NAME = 'Clínica Prueba Norte';

/** What the deployment and the API answer to a signed-in user with one clinic. */
const ANSWERS: Readonly<Record<string, unknown>> = {
  [RUNTIME_CONFIG_FILE]: {
    apiUrl: API,
    authUrl: 'https://auth.dentasoft.test',
    storageUrl: 'https://s3.dentasoft.test',
  },
  'assets/i18n/es.json': translations,
  [`${API}/api/v1/me`]: {
    clinics: [
      {
        clinicId: '0198a000-0000-7000-8000-000000000001',
        name: CLINIC_NAME,
        roles: ['ADMIN_CLINICA'],
        suspended: false,
      },
    ],
    invitations: [],
  },
  [`${API}/api/v1/clinic/preferences`]: { chosen: {}, effective: { language: 'ES' }, version: 0 },
  [`${API}/api/v1/clinic/setup`]: [{ step: 'OPENING_HOURS', state: 'PENDING' }],
};

/**
 * Answers every request a moment later, as a server does: nothing is ready in the tick the app
 * initializers start in, config.json included.
 */
class LateAnswers implements HttpBackend {
  static asked: string[] = [];

  handle(request: HttpRequest<unknown>): Observable<HttpEvent<unknown>> {
    LateAnswers.asked.push(request.url);
    return timer(0).pipe(
      map(() => {
        const body = request.url.startsWith('assets/icons/')
          ? '<svg xmlns="http://www.w3.org/2000/svg"></svg>'
          : ANSWERS[request.url];
        if (body === undefined) {
          throw new HttpErrorResponse({ status: 404, url: request.url });
        }
        return new HttpResponse({ status: 200, url: request.url, body });
      }),
    );
  }
}

// A smoke test of the whole app (#171): the configuration main.ts starts it with, not a selection
// of its providers, so an initializer that breaks the start fails here and not only in a browser.
describe('App', () => {
  beforeEach(() => (LateAnswers.asked = []));
  afterEach(() => sessionStorage.removeItem(ACTIVE_CLINIC_KEY));

  it('starts with the configuration of main.ts and renders the home page', async () => {
    TestBed.configureTestingModule({
      providers: [
        appConfig.providers,
        { provide: HttpBackend, useClass: LateAnswers },
        { provide: BROWSER_LOCATION, useValue: { origin: APP, assign: vi.fn() } },
        {
          provide: OidcSecurityService,
          useValue: {
            checkAuth: () => of({ isAuthenticated: true }),
            isAuthenticated$: of({ isAuthenticated: true }),
            userData: () => ({ userData: { sub: 'user-1', name: 'Ana Prueba' }, allUserData: [] }),
            getAccessToken: () => of('token'),
            getPayloadFromAccessToken: () => of({}),
          },
        },
      ],
    });

    // Injecting anything runs the app initializers, as bootstrapApplication does.
    await TestBed.inject(ApplicationInitStatus).donePromise;
    const fixture = TestBed.createComponent(App);
    await TestBed.inject(Router).navigateByUrl('/');
    await fixture.whenStable();

    const page = fixture.nativeElement as HTMLElement;
    expect(page.querySelector('app-shell')).not.toBeNull();
    expect(page.querySelector('.topbar__brand')?.textContent).toContain(translations.app.name);
    expect(page.querySelector('app-clinic-menu button')?.textContent).toContain(CLINIC_NAME);
    expect(page.querySelector('app-home h1')?.textContent).toContain(translations.home.title);
    expect(page.querySelector('app-setup-list h2')?.textContent).toContain(
      translations.home.setup.title,
    );
  });

  // Whoever has not accepted their invitation yet reads «Aceptar la invitación y entrar» there.
  it.each(['/ayuda', '/ayuda/dar-una-cita', '/ayuda/no-existe'])(
    'opens %s without a session, asking neither the API nor Keycloak',
    async (address) => {
      const authorize = vi.fn();
      const assign = vi.fn();
      TestBed.configureTestingModule({
        providers: [
          appConfig.providers,
          { provide: HttpBackend, useClass: LateAnswers },
          { provide: BROWSER_LOCATION, useValue: { origin: APP, assign } },
          {
            provide: OidcSecurityService,
            useValue: {
              checkAuth: () => of({ isAuthenticated: false }),
              isAuthenticated$: of({ isAuthenticated: false }),
              userData: () => ({ userData: null, allUserData: [] }),
              getAccessToken: () => of(''),
              authorize,
            },
          },
        ],
      });

      await TestBed.inject(ApplicationInitStatus).donePromise;
      const fixture = TestBed.createComponent(App);
      await TestBed.inject(Router).navigateByUrl(address);
      await fixture.whenStable();

      expect(TestBed.inject(Router).url).toBe(address);
      expect((fixture.nativeElement as HTMLElement).querySelector('h1')?.textContent).toBeTruthy();
      expect(authorize).not.toHaveBeenCalled();
      expect(assign).not.toHaveBeenCalled();
      // Only the files of the app itself: its configuration, its texts and its icons.
      expect(LateAnswers.asked).not.toHaveLength(0);
      expect(LateAnswers.asked.filter((url) => /^https?:/.test(url))).toEqual([]);
    },
  );
});
