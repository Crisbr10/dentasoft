import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnInit,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { list2 } from '../../api/fn/locations-controller/list-2';
import { list1 } from '../../api/fn/practitioner-roles-controller/list-1';
import { PreferencesDetails } from '../../api/models/preferences-details';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import {
  INTERFACE_LANGUAGES,
  InterfaceLanguage,
  UserPreferences,
} from '../../core/preferences/user-preferences';
import { FormActions } from '../../shared/forms/form-actions';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { OwnAgendaColorForm } from './own-agenda-color-form';

export type AgendaView = NonNullable<NonNullable<PreferencesDetails['chosen']>['agendaView']>;

export const AGENDA_VIEWS: readonly AgendaView[] = ['DAY', 'WEEK'];

/** The backend's page limit: a clinic has fewer active practitioners or rooms than that. */
const OPTIONS_PAGE_SIZE = 100;

interface Option {
  readonly id: string;
  readonly name: string;
}

/**
 * The user's own preferences in the active clinic (M02-T10), for every role: the interface
 * language, and the view, practitioner and room the agenda opens with. A practitioner or room that
 * was chosen and is no longer active is not offered, and the page says it no longer counts. A
 * dentist or hygienist also changes the colour of their own record here.
 */
@Component({
  selector: 'app-preferences-home',
  imports: [
    FormActions,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    OwnAgendaColorForm,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <h2 id="preferences-title">{{ 'preferences.title' | transloco }}</h2>
    <p class="preferences__intro">{{ 'preferences.intro' | transloco }}</p>

    @if (loading()) {
      <p class="preferences__loading" role="status">
        <mat-spinner diameter="20" aria-hidden="true" />
        <span>{{ 'preferences.loading' | transloco }}</span>
      </p>
    } @else if (loadFailed()) {
      <p role="alert">{{ 'preferences.loadError' | transloco }}</p>
      <button mat-stroked-button type="button" (click)="load()">
        <mat-icon svgIcon="refresh" />
        {{ 'preferences.retry' | transloco }}
      </button>
    } @else {
      <form
        class="preferences__form"
        [attr.aria-labelledby]="'preferences-title'"
        [formGroup]="form"
      >
        <mat-form-field [subscriptSizing]="'dynamic'">
          <mat-label>{{ 'preferences.language' | transloco }}</mat-label>
          <mat-select formControlName="language">
            @for (language of languages; track language) {
              <mat-option [value]="language">
                {{ 'preferences.languages.' + language | transloco }}
              </mat-option>
            }
          </mat-select>
          @if (singleLanguage) {
            <mat-hint>{{ 'preferences.onlySpanish' | transloco }}</mat-hint>
          }
        </mat-form-field>

        <mat-form-field [subscriptSizing]="'dynamic'">
          <mat-label>{{ 'preferences.agendaView' | transloco }}</mat-label>
          <mat-select formControlName="agendaView">
            <mat-option [value]="null">{{ 'preferences.byDefault' | transloco }}</mat-option>
            @for (view of views; track view) {
              <mat-option [value]="view">{{ 'preferences.views.' + view | transloco }}</mat-option>
            }
          </mat-select>
          <mat-hint>{{ 'preferences.agendaViewHint' | transloco }}</mat-hint>
        </mat-form-field>

        <mat-form-field [subscriptSizing]="'dynamic'">
          <mat-label>{{ 'preferences.practitioner' | transloco }}</mat-label>
          <mat-select formControlName="defaultPractitionerId">
            <mat-option [value]="null">{{ 'preferences.byDefault' | transloco }}</mat-option>
            @for (practitioner of practitioners(); track practitioner.id) {
              <mat-option [value]="practitioner.id">{{ practitioner.name }}</mat-option>
            }
          </mat-select>
          <mat-hint>
            @if (practitionerGone()) {
              {{ 'preferences.practitionerGone' | transloco }}
            } @else {
              {{ 'preferences.practitionerHint' | transloco }}
            }
          </mat-hint>
        </mat-form-field>

        <mat-form-field [subscriptSizing]="'dynamic'">
          <mat-label>{{ 'preferences.location' | transloco }}</mat-label>
          <mat-select formControlName="defaultLocationId">
            <mat-option [value]="null">{{ 'preferences.noLocation' | transloco }}</mat-option>
            @for (location of locations(); track location.id) {
              <mat-option [value]="location.id">{{ location.name }}</mat-option>
            }
          </mat-select>
          @if (locationGone()) {
            <mat-hint>{{ 'preferences.locationGone' | transloco }}</mat-hint>
          }
        </mat-form-field>

        <app-form-actions
          [form]="form"
          [saving]="saving()"
          [failure]="failure()"
          (save)="save()"
          (discard)="discard()"
        />
        <p class="preferences__notice" role="status">
          @if (saved()) {
            {{ 'preferences.saved' | transloco }}
          }
        </p>
      </form>
    }

    @if (practitionerRole()) {
      <app-own-agenda-color-form />
    }
  `,
  styles: `
    :host {
      display: block;
      max-inline-size: 40rem;
    }

    .preferences__intro {
      margin-block: 0 var(--ds-space-4);
      color: var(--mat-sys-on-surface-variant);
    }

    .preferences__loading {
      display: flex;
      align-items: center;
      gap: var(--ds-space-2);
    }

    .preferences__form {
      display: flex;
      flex-direction: column;
      gap: var(--ds-space-4);
    }

    .preferences__notice {
      min-block-size: 1.5em;
      margin: 0;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PreferencesHome implements OnInit {
  private readonly api = inject(Api);
  private readonly preferences = inject(UserPreferences);
  private readonly clinic = inject(ActiveClinic);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected readonly languages = INTERFACE_LANGUAGES;
  /** While there is only one language, it is shown but cannot be changed. */
  protected readonly singleLanguage = INTERFACE_LANGUAGES.length < 2;
  protected readonly views = AGENDA_VIEWS;

  protected readonly practitioners = signal<readonly Option[]>([]);
  protected readonly locations = signal<readonly Option[]>([]);
  private readonly optionsLoaded = signal(false);
  private readonly optionsFailed = signal(false);

  protected readonly loading = computed(
    () =>
      !this.optionsFailed() &&
      !this.preferences.failed() &&
      (this.preferences.current() === null || !this.optionsLoaded()),
  );
  protected readonly loadFailed = computed(
    () =>
      this.optionsFailed() || (this.preferences.failed() && this.preferences.current() === null),
  );
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly saved = signal(false);

  /** Only a dentist or a hygienist has a record of their own whose colour they change. */
  protected readonly practitionerRole = computed(() => {
    const role = this.clinic.role();
    return role === 'ODONTOLOGO' || role === 'HIGIENISTA';
  });

  /** The chosen practitioner is no longer an active one: it is ignored. */
  protected readonly practitionerGone = computed(() =>
    this.gone(this.preferences.current()?.chosen?.defaultPractitionerId, this.practitioners()),
  );
  protected readonly locationGone = computed(() =>
    this.gone(this.preferences.current()?.chosen?.defaultLocationId, this.locations()),
  );

  protected readonly form = new FormGroup({
    language: new FormControl<InterfaceLanguage | null>({
      value: null,
      disabled: this.singleLanguage,
    }),
    agendaView: new FormControl<AgendaView | null>(null),
    defaultPractitionerId: new FormControl<string | null>(null),
    defaultLocationId: new FormControl<string | null>(null),
  });

  constructor() {
    // Fills the form once both the preferences and the options are there.
    effect(() => {
      const details = this.preferences.current();
      if (details && this.optionsLoaded()) {
        untracked(() => this.fill(details));
      }
    });
  }

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.optionsFailed.set(false);
    try {
      // The backend's default order is the name; no sort is sent (see issue #160).
      const [practitioners, locations] = await Promise.all([
        this.api.invoke(list1, {
          status: 'ACTIVE',
          pageable: { page: 0, size: OPTIONS_PAGE_SIZE },
        }),
        this.api.invoke(list2, {
          status: 'ACTIVE',
          pageable: { page: 0, size: OPTIONS_PAGE_SIZE },
        }),
        this.preferences.ensureLoaded(),
      ]);
      this.practitioners.set(
        (practitioners.content ?? []).map((p) => ({ id: p.id ?? '', name: p.displayName ?? '' })),
      );
      this.locations.set(
        (locations.content ?? []).map((l) => ({ id: l.id ?? '', name: l.name ?? '' })),
      );
      this.optionsLoaded.set(true);
    } catch {
      this.optionsFailed.set(true);
    }
  }

  protected async save(): Promise<void> {
    this.saved.set(false);
    const value = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    try {
      if (this.form.controls.language.enabled && this.form.controls.language.dirty) {
        await this.preferences.setLanguage(value.language);
      }
      const details = await this.preferences.save({
        // A missing value goes back to the clinic's default; a missing version, to the first save.
        agendaView: value.agendaView ?? undefined,
        defaultPractitionerId: value.defaultPractitionerId ?? undefined,
        defaultLocationId: value.defaultLocationId ?? undefined,
        version: this.preferences.current()?.version ?? undefined,
      });
      this.fill(details);
      this.saved.set(true);
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
      focusFirstInvalid(this.form, this.host.nativeElement);
    } finally {
      this.saving.set(false);
    }
  }

  protected discard(): void {
    this.fill(this.preferences.current());
    this.failure.set(null);
    this.saved.set(false);
  }

  /** A choice that is no longer offered is left out: saving it again would be refused. */
  private fill(details: PreferencesDetails | null): void {
    const chosen = details?.chosen;
    this.form.reset({
      language: details?.effective?.language ?? null,
      agendaView: chosen?.agendaView ?? null,
      defaultPractitionerId: this.offered(chosen?.defaultPractitionerId, this.practitioners()),
      defaultLocationId: this.offered(chosen?.defaultLocationId, this.locations()),
    });
  }

  private offered(id: string | null | undefined, options: readonly Option[]): string | null {
    return id && options.some((option) => option.id === id) ? id : null;
  }

  private gone(id: string | null | undefined, options: readonly Option[]): boolean {
    return !!id && this.optionsLoaded() && !options.some((option) => option.id === id);
  }
}
