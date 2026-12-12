import { formatDate, formatNumber } from '@angular/common';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ApplicationInitStatus, LOCALE_ID } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { DateAdapter, MAT_DATE_LOCALE } from '@angular/material/core';
import { TranslocoService } from '@jsverse/transloco';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { of } from 'rxjs';

import { appConfig } from './app.config';
import { RUNTIME_CONFIG_FILE, RuntimeConfigStore } from './core/config/runtime-config';
import { DEFAULT_LANG, provideI18n } from './core/i18n/i18n';
import { DayMonthYearDateAdapter } from './shared/forms/dates';

describe('appConfig', () => {
  // The app did not start (#171): an initializer needed the API client while config.json, which
  // holds its URL, was still on its way. Angular starts every initializer in the same tick.
  it('starts when config.json arrives after the initializers have begun', async () => {
    TestBed.configureTestingModule({
      providers: [
        appConfig.providers,
        provideHttpClientTesting(),
        {
          provide: OidcSecurityService,
          useValue: {
            checkAuth: () => of({ isAuthenticated: false }),
            isAuthenticated$: of({ isAuthenticated: false }),
            userData: () => ({ userData: null, allUserData: [] }),
          },
        },
      ],
    });
    // Injecting anything runs the app initializers, as bootstrapApplication does.
    const status = TestBed.inject(ApplicationInitStatus);
    expect(TestBed.inject(RuntimeConfigStore).peek()).toBeNull();

    TestBed.inject(HttpTestingController).expectOne(RUNTIME_CONFIG_FILE).flush({
      apiUrl: 'https://api.dentasoft.test',
      authUrl: 'https://auth.dentasoft.test',
      storageUrl: 'https://s3.dentasoft.test',
    });

    await expect(status.donePromise).resolves.toBeUndefined();
  });

  it('uses the Spanish locale for dates and numbers', () => {
    expect(appConfig.providers).toContainEqual({ provide: LOCALE_ID, useValue: 'es' });
    expect(formatNumber(12345.67, 'es', '1.2-2')).toBe('12.345,67');
    expect(formatDate('2026-11-23T10:00:00Z', 'EEEE', 'es', 'UTC')).toBe('lunes');
  });

  // #234: date fields followed the browser's language, which read 03/04/1980 as 4 March in English.
  it('reads date fields as dd/mm/yyyy in Spanish, whatever the browser language', () => {
    const providers = appConfig.providers.flat();

    expect(providers).toContainEqual({ provide: DateAdapter, useClass: DayMonthYearDateAdapter });
    expect(providers).toContainEqual({ provide: MAT_DATE_LOCALE, useValue: 'es-ES' });
  });

  it('uses Spanish as the default and fallback language', () => {
    TestBed.configureTestingModule({ providers: [provideI18n()] });
    const transloco = TestBed.inject(TranslocoService);

    expect(DEFAULT_LANG).toBe('es');
    expect(transloco.getDefaultLang()).toBe('es');
    expect(transloco.config.fallbackLang).toBe('es');
    expect(transloco.getAvailableLangs()).toEqual(['es']);
  });
});
