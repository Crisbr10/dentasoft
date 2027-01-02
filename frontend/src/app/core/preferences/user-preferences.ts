import {
  EnvironmentProviders,
  Injectable,
  Injector,
  computed,
  effect,
  inject,
  provideAppInitializer,
  signal,
} from '@angular/core';
import { TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { setLanguage } from '../../api/fn/me-controller/set-language';
import { hideSetup } from '../../api/fn/preferences-controller/hide-setup';
import { preferences } from '../../api/fn/preferences-controller/preferences';
import { updatePreferences } from '../../api/fn/preferences-controller/update-preferences';
import { PreferencesDetails } from '../../api/models/preferences-details';
import { UpdatePreferencesRequest } from '../../api/models/update-preferences-request';
import { ActiveClinic } from '../clinic/active-clinic';
import { RuntimeConfigStore } from '../config/runtime-config';
import { DEFAULT_LANG } from '../i18n/i18n';

/** A language of the interface, as the backend names it (InterfaceLanguage). */
export type InterfaceLanguage = NonNullable<PreferencesDetails['effective']>['language'] & string;

/** The languages the interface is available in; the backend accepts the same ones. */
export const INTERFACE_LANGUAGES: readonly InterfaceLanguage[] = ['ES'];

/** The Transloco language of an interface language: `ES` is `es`. */
export function translocoLang(language: InterfaceLanguage): string {
  return language.toLowerCase();
}

/**
 * The signed-in user's preferences (M02-T10), stored in the backend so they follow the user to any
 * browser. The interface language is applied as soon as /api/v1/me is read, at login, and again with
 * what applies in each clinic (GET /api/v1/clinic/preferences) whenever the active clinic changes.
 * The agenda (M06) reads the default view, practitioner and room from `current`.
 */
@Injectable({ providedIn: 'root' })
export class UserPreferences {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly transloco = inject(TranslocoService);

  /** The preferences read for one clinic. */
  private readonly state = signal<{ clinicId: string; details: PreferencesDetails } | null>(null);
  /** Counts the reads: only the latest one may change the state. */
  private reads = 0;
  private loading: { clinicId: string; promise: Promise<void> } | null = null;

  /** The preferences in the active clinic; null until they are read, or without a clinic. */
  readonly current = computed<PreferencesDetails | null>(() => {
    const state = this.state();
    return state !== null && state.clinicId === this.clinic.id() ? state.details : null;
  });

  /** The last read failed: the defaults of the interface apply meanwhile. */
  readonly failed = signal(false);

  /** In a clinic, what applies there; before choosing one, the user's own choice. */
  private readonly language = computed<InterfaceLanguage | null>(
    () => this.current()?.effective?.language ?? this.clinic.language() ?? null,
  );

  constructor() {
    effect(() => {
      const clinicId = this.clinic.id();
      // What failed in the clinic left says nothing about this one.
      this.failed.set(false);
      if (clinicId) {
        void this.load(clinicId);
      }
    });
    effect(() => this.apply(this.language()));
  }

  /** Reads the preferences of the active clinic unless a read is already on its way. */
  async ensureLoaded(): Promise<void> {
    const clinicId = this.clinic.id();
    if (clinicId) {
      await this.load(clinicId);
    }
  }

  /** Reads the preferences of the active clinic again, as after changing the language. */
  async reload(): Promise<void> {
    const clinicId = this.clinic.id();
    if (clinicId) {
      this.loading = null;
      await this.load(clinicId);
    }
  }

  /** Replaces the user's choices in the active clinic; throws what the API answered. */
  async save(body: UpdatePreferencesRequest): Promise<PreferencesDetails> {
    return this.keep(() => this.api.invoke(updatePreferences, { body }));
  }

  /**
   * Hides or shows again the list «Pon en marcha tu clínica» of the home page (M00-T29), only for
   * the user in the active clinic; throws what the API answered.
   */
  async hideSetup(hidden: boolean): Promise<void> {
    await this.keep(() => this.api.invoke(hideSetup, { body: { hidden } }));
  }

  /** What a change left, unless the user is already in another clinic. */
  private async keep(change: () => Promise<PreferencesDetails>): Promise<PreferencesDetails> {
    const clinicId = this.clinic.id();
    const details = await change();
    if (clinicId && clinicId === this.clinic.id()) {
      this.reads++;
      this.state.set({ clinicId, details });
    }
    return details;
  }

  /** Sets the user's language in every clinic, or follows the clinic's with null. */
  async setLanguage(language: InterfaceLanguage | null): Promise<void> {
    // Without a language, the clinic's applies.
    await this.api.invoke(setLanguage, { body: { language: language ?? undefined } });
    await Promise.all([this.clinic.load(), this.reload()]);
  }

  /** Calls for the same clinic while a read is on its way share it. */
  private load(clinicId: string): Promise<void> {
    if (this.loading?.clinicId !== clinicId) {
      const promise = this.read(clinicId).finally(() => {
        if (this.loading?.promise === promise) {
          this.loading = null;
        }
      });
      this.loading = { clinicId, promise };
    }
    return this.loading.promise;
  }

  private async read(clinicId: string): Promise<void> {
    const read = ++this.reads;
    try {
      const details = await this.api.invoke(preferences);
      if (read === this.reads) {
        this.state.set({ clinicId, details });
        this.failed.set(false);
      }
    } catch {
      // Without them the interface keeps its defaults; the screen offers to try again.
      if (read === this.reads) {
        this.failed.set(true);
      }
    }
  }

  private apply(language: InterfaceLanguage | null): void {
    const lang = language ? translocoLang(language) : DEFAULT_LANG;
    const available = this.transloco.getAvailableLangs() as readonly (string | { id: string })[];
    const known = available.some(
      (entry) => (typeof entry === 'string' ? entry : entry.id) === lang,
    );
    const target = known ? lang : DEFAULT_LANG;
    if (this.transloco.getActiveLang() !== target) {
      this.transloco.setActiveLang(target);
    }
  }
}

/**
 * Creates UserPreferences at start, so it applies the user's preferences at login and on every
 * clinic change without any screen asking for it.
 */
export function provideUserPreferences(): EnvironmentProviders {
  return provideAppInitializer(async () => {
    const injector = inject(Injector);
    // Angular starts every initializer in the same tick, so config.json may still be on its
    // way. UserPreferences needs the API client, whose URL comes from it: create it only after.
    await inject(RuntimeConfigStore).load();
    injector.get(UserPreferences);
  });
}
