import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  OnInit,
  Signal,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import {
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, merge } from 'rxjs';

import { Api } from '../../api/api';
import { list3 } from '../../api/fn/clinic-users-controller/list-3';
import { create1 } from '../../api/fn/practitioner-roles-controller/create-1';
import { update } from '../../api/fn/practitioner-roles-controller/update';
import { ClinicUserDetails } from '../../api/models/clinic-user-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { PractitionerRoleRequest } from '../../api/models/practitioner-role-request';
import { ClinicRole } from '../../core/clinic/active-clinic';
import { ControlError } from '../../shared/forms/control-error';
import { FormActions } from '../../shared/forms/form-actions';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { displayName } from '../clinic-users/clinic-user-names';
import { CLINICAL_ROLES } from './missing-record';
import {
  DISPLAY_NAME_MAX,
  PROVINCES,
  SPECIALTIES,
  Specialty,
  agendaColor,
  licenseError,
  licenseErrorState,
  licenseNumber,
  licenseRules,
  personName,
} from './practitioner-rules';

/** Users read per request (the backend accepts up to 50). */
const USERS_PAGE_SIZE = 50;

/** The colour a new practitioner starts with; the native picker always has one. */
const DEFAULT_COLOR = '#1E88E5';

/** A choice of the user select: a clinic member, or the linked user when it is no longer one. */
interface UserOption {
  readonly userId: string;
  readonly name: string | null;
  /** The member's clinical role shown next to the name: the first one they have. */
  readonly role: ClinicRole | null;
}

/** What the form saved, so the list can show it. */
export interface SavedPractitioner {
  readonly practitioner: PractitionerDetails;
  readonly created: boolean;
}

/** The first of the member's roles that is clinical, or null. */
function clinicalRole(user: ClinicUserDetails | undefined): ClinicRole | null {
  return (user?.roles ?? []).find((role) => CLINICAL_ROLES.includes(role)) ?? null;
}

/**
 * Active, with ODONTOLOGO or HIGIENISTA among their roles; a pending invitation counts, as in the
 * backend.
 */
function eligible(user: ClinicUserDetails): boolean {
  return user.active === true && clinicalRole(user) !== null;
}

/**
 * Creates a practitioner record of the active clinic (POST /api/v1/clinic/practitioner-roles) or,
 * with `practitioner`, replaces one's data with the version the user saw (PUT …/{id}), as M02-T06
 * defines them. The fields are checked as the backend checks them; the backend checks them again,
 * and its conflicts (repeated licence, user already linked, area that does not suit the user's
 * role, version) come as its ProblemDetail. The linked user, optional, is a clinic member with the
 * role ODONTOLOGO or HIGIENISTA among theirs, pending invitations included, and cannot change once set. Only for
 * ADMIN_CLINICA: the list of users it reads is theirs alone.
 */
@Component({
  selector: 'app-practitioner-form',
  imports: [
    Alert,
    ControlError,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    @let editing = practitioner();
    @let title =
      editing
        ? ('practitioners.form.editTitle' | transloco: { name: editing.displayName })
        : ('practitioners.form.newTitle' | transloco);
    <app-form-section [level]="3" [title]="title">
      <form [attr.aria-label]="title" [formGroup]="form">
        <app-form-grid>
          <mat-form-field span="m">
            <mat-label>{{ 'practitioners.form.displayName' | transloco }}</mat-label>
            <input matInput formControlName="displayName" autocomplete="off" required />
            <mat-error>
              @if (nameInvalid()) {
                {{ 'forms.errors.personName' | transloco }}
              } @else {
                <app-control-error [control]="form.controls.displayName" />
              }
            </mat-error>
          </mat-form-field>

          <mat-form-field span="m">
            <mat-label>{{ 'practitioners.form.area' | transloco }}</mat-label>
            <mat-select formControlName="specialty" required>
              @for (area of specialties; track area) {
                <mat-option [value]="area">{{
                  'practitioners.areas.' + area | transloco
                }}</mat-option>
              }
            </mat-select>
            <mat-error><app-control-error [control]="form.controls.specialty" /></mat-error>
          </mat-form-field>

          <fieldset class="practitioner-form__license" span="full">
            <legend>{{ 'practitioners.form.license' | transloco }}</legend>
            <p class="practitioner-form__hint">
              {{ 'practitioners.form.licenseHint' | transloco }}
            </p>
            <app-form-grid>
              <mat-form-field span="m">
                <mat-label>{{ 'practitioners.form.licenseProvince' | transloco }}</mat-label>
                <mat-select
                  formControlName="licenseProvince"
                  [attr.data-form-error]="licenseMissing() === 'licenseProvince' ? '' : null"
                  [errorStateMatcher]="licenseMatcher"
                  [aria-describedby]="licenseDescribedBy()"
                >
                  <mat-option [value]="null">{{
                    'practitioners.form.noLicense' | transloco
                  }}</mat-option>
                  @for (code of provinces; track code) {
                    <mat-option [value]="code">{{
                      'practitioners.provinces.' + code | transloco
                    }}</mat-option>
                  }
                </mat-select>
                <mat-error
                  ><app-control-error [control]="form.controls.licenseProvince"
                /></mat-error>
              </mat-form-field>
              <mat-form-field span="m">
                <mat-label>{{ 'practitioners.form.licenseNumber' | transloco }}</mat-label>
                <input
                  matInput
                  formControlName="licenseNumber"
                  [attr.data-form-error]="licenseMissing() === 'licenseNumber' ? '' : null"
                  autocomplete="off"
                  spellcheck="false"
                  [attr.autocapitalize]="'characters'"
                  [errorStateMatcher]="licenseMatcher"
                  [aria-describedby]="licenseDescribedBy()"
                />
                <mat-error>
                  @if (numberInvalid()) {
                    {{ 'practitioners.form.errors.licenseNumber' | transloco }}
                  } @else {
                    <app-control-error [control]="form.controls.licenseNumber" />
                  }
                </mat-error>
              </mat-form-field>
            </app-form-grid>
            <p id="practitioner-license-error" class="practitioner-form__license-error">
              @if (shownLicenseError(); as error) {
                {{ 'practitioners.form.errors.' + error | transloco }}
              }
            </p>
          </fieldset>

          <div class="practitioner-form__color" span="m">
            <label for="practitioner-color">{{ 'practitioners.form.color' | transloco }}</label>
            <input
              id="practitioner-color"
              type="color"
              formControlName="agendaColor"
              [attr.aria-describedby]="'practitioner-color-value practitioner-color-error'"
            />
            <span id="practitioner-color-value" class="practitioner-form__color-value">{{
              color()
            }}</span>
            <span id="practitioner-color-error" class="practitioner-form__license-error"
              ><app-control-error [control]="form.controls.agendaColor"
            /></span>
          </div>

          <mat-form-field span="m">
            <mat-label>{{ 'practitioners.form.user' | transloco }}</mat-label>
            <mat-select formControlName="userId">
              <mat-option [value]="null">{{ 'practitioners.form.noUser' | transloco }}</mat-option>
              @for (user of userOptions(); track user.userId) {
                <mat-option [value]="user.userId">
                  @if (user.name !== null && user.role !== null) {
                    {{
                      'practitioners.form.userOption'
                        | transloco: { name: user.name, role: 'roles.' + user.role | transloco }
                    }}
                  } @else {
                    {{ 'practitioners.form.linkedUser' | transloco }}
                  }
                </mat-option>
              }
            </mat-select>
            <mat-hint>
              {{
                (userFixed() ? 'practitioners.form.userFixed' : 'practitioners.form.userHint')
                  | transloco
              }}
            </mat-hint>
            <mat-error>
              @if (userMissing(); as missing) {
                {{ 'practitioners.form.errors.' + missing | transloco }}
              } @else {
                <app-control-error [control]="form.controls.userId" />
              }
            </mat-error>
          </mat-form-field>
        </app-form-grid>
        @if (usersState() === 'failed') {
          @if (newFor() && !editing) {
            <app-alert kind="error">
              {{ 'practitioners.form.invitedLoadError' | transloco }}
            </app-alert>
            <button
              mat-stroked-button
              type="button"
              class="practitioner-form__retry"
              (click)="loadUsers()"
            >
              {{ 'practitioners.list.retry' | transloco }}
            </button>
          } @else {
            <p class="practitioner-form__hint">
              {{ 'practitioners.form.usersLoadError' | transloco }}
            </p>
          }
        } @else if (invitedUnknown() && !editing) {
          <app-alert kind="warning">
            {{ 'practitioners.form.invitedUnknown' | transloco }}
          </app-alert>
        }

        <app-form-actions
          [form]="form"
          [saving]="saving()"
          [failure]="failure()"
          [saveKey]="editing ? 'forms.save' : 'practitioners.form.create'"
          (save)="save()"
          (discard)="discard()"
        />
        @if (editing) {
          <div class="practitioner-form__cancel">
            <button mat-button type="button" (click)="cancelled.emit()">
              {{ 'practitioners.form.cancelEdit' | transloco }}
            </button>
          </div>
        }
      </form>
    </app-form-section>
  `,
  styles: `
    // A block of the settings page (M00-T19): its width is the page's, its fields' the grid's.
    :host {
      display: block;
    }

    form > app-form-grid {
      margin-block-end: var(--ds-space-4);
    }

    .practitioner-form__license {
      margin: 0;
      padding: 0;
      border: none;

      legend {
        font: var(--mat-sys-body-large);
        padding: 0;
      }
    }

    .practitioner-form__hint {
      margin-block: 0 var(--ds-space-2);
      color: var(--mat-sys-on-surface-variant);
      font: var(--mat-sys-body-small);
    }

    .practitioner-form__retry {
      margin-block: var(--ds-space-2) var(--ds-space-4);
    }

    .practitioner-form__license-error {
      margin: 0;
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }

    // The colour is always written; the swatch only adds to it (Modern Web Guidance «color»). It
    // sits in the form grid, level with the field next to it.
    .practitioner-form__color {
      display: flex;
      align-items: center;
      align-self: start;
      gap: var(--ds-space-3);
      // The outlined field next to it is 56 px high and its text box 40: the same offset.
      padding-block-start: var(--ds-space-2);

      input {
        block-size: calc(var(--ds-space-8) + var(--ds-space-2));
        aspect-ratio: 6 / 5;
        padding: calc(var(--ds-space-1) / 2);
        border: var(--ds-border-width) solid var(--mat-sys-outline);
        border-radius: var(--ds-radius-sm);
        background: var(--mat-sys-surface);
        // The swatch is the information: forced colours must not repaint it.
        forced-color-adjust: none;
      }
    }

    .practitioner-form__color-value {
      font-family: monospace;
    }

    .practitioner-form__cancel {
      display: flex;
      justify-content: flex-end;
      margin-block-start: var(--ds-space-2);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PractitionerForm implements OnInit {
  private readonly api = inject(Api);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  /** The record to edit; none for a new one. */
  readonly practitioner = input<PractitionerDetails | null>(null);
  /** The user a new record is for, chosen once the users are read (M00-T28). */
  readonly newFor = input<string | null>(null);
  readonly saved = output<SavedPractitioner>();
  /** The user left the edit without saving. */
  readonly cancelled = output<void>();

  protected readonly specialties = SPECIALTIES;
  protected readonly provinces = PROVINCES;
  protected readonly licenseMatcher = licenseErrorState;

  /** Before the form, whose validator reads it. */
  protected readonly usersState = signal<'loading' | 'ready' | 'failed'>('loading');

  protected readonly form = new FormGroup(
    {
      displayName: new FormControl('', {
        nonNullable: true,
        validators: [Validators.required, Validators.maxLength(DISPLAY_NAME_MAX), personName],
      }),
      specialty: new FormControl<Specialty | null>(null, { validators: [Validators.required] }),
      licenseProvince: new FormControl<string | null>(null),
      licenseNumber: new FormControl('', { nonNullable: true, validators: [licenseNumber] }),
      agendaColor: new FormControl(DEFAULT_COLOR, {
        nonNullable: true,
        validators: [Validators.required, agendaColor],
      }),
      userId: new FormControl<string | null>(null, {
        validators: [() => this.invitedNotRead()],
      }),
    },
    { validators: licenseRules },
  );
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);

  /** The clinic's users, read once; the select offers those who may be linked. */
  private readonly users = signal<readonly ClinicUserDetails[]>([]);
  /** {@link newFor} while it is one of the choices and has no record yet: not the user's change. */
  private suggested: string | null = null;

  /** Why the user of {@link newFor} could not be chosen yet, which stops the save (#352). */
  protected readonly userMissing = this.watch((): string | null => {
    const errors = this.form.controls.userId.errors;
    return errors?.['userLoading'] ? 'userLoading' : errors?.['userFailed'] ? 'userFailed' : null;
  });

  /** The users were read, and the one of {@link newFor} is not among those who may be linked. */
  protected readonly invitedUnknown = computed(
    () =>
      this.usersState() === 'ready' &&
      !!this.newFor() &&
      !this.userOptions().some((option) => option.userId === this.newFor()),
  );

  protected readonly color = toSignal(
    this.form.controls.agendaColor.valueChanges.pipe(map((value) => value.toUpperCase())),
    { initialValue: DEFAULT_COLOR },
  );

  /** A name with no letters or with invisible characters (an error ControlError does not know). */
  protected readonly nameInvalid = this.watch(() => {
    const control = this.form.controls.displayName;
    return control.hasError('personName') && !control.hasError('server');
  });

  protected readonly numberInvalid = this.watch(() => {
    const control = this.form.controls.licenseNumber;
    return control.hasError('licenseNumber') && !control.hasError('server');
  });

  /** The licence as a whole once one of its fields was touched, and a missing one once the area was. */
  protected readonly shownLicenseError = this.watch(() => {
    const { licenseProvince, licenseNumber, specialty } = this.form.controls;
    const error = licenseError(this.form);
    if (licenseProvince.touched || licenseNumber.touched) {
      return error;
    }
    // Once the area asks for a licence, say that it is missing without waiting for the save (M00-T19).
    return error === 'licenseGiven' && specialty.touched ? error : null;
  });

  /** The field to go to when the licence as a whole is wrong. */
  protected readonly licenseMissing = this.watch(() => {
    const error = licenseError(this.form);
    if (!error) {
      return null;
    }
    return error === 'licenseComplete' && this.form.controls.licenseProvince.value !== null
      ? 'licenseNumber'
      : 'licenseProvince';
  });

  protected readonly licenseDescribedBy = computed(() =>
    this.shownLicenseError() ? 'practitioner-license-error' : '',
  );

  protected readonly userFixed = computed(() => !!this.practitioner()?.userId);

  protected readonly userOptions = computed<readonly UserOption[]>(() => {
    const users = this.users();
    const options: UserOption[] = users.flatMap((user) =>
      eligible(user) && user.userId
        ? [{ userId: user.userId, name: displayName(user), role: clinicalRole(user) }]
        : [],
    );
    const linked = this.practitioner()?.userId;
    if (linked && !options.some((option) => option.userId === linked)) {
      const user = users.find((candidate) => candidate.userId === linked);
      options.push({
        userId: linked,
        name: user ? displayName(user) : null,
        role: clinicalRole(user),
      });
    }
    return options;
  });

  constructor() {
    // A new record, or another one to edit: the form shows its data.
    effect(() => {
      const practitioner = this.practitioner();
      untracked(() => {
        this.fill(practitioner);
        this.failure.set(null);
        if (practitioner) {
          this.focusName();
        }
      });
    });
  }

  ngOnInit(): void {
    void this.loadUsers();
  }

  protected async save(): Promise<void> {
    const editing = this.practitioner();
    const body = this.body();
    this.saving.set(true);
    this.failure.set(null);
    try {
      const practitioner = editing
        ? await this.api.invoke(update, {
            id: editing.id ?? '',
            body: { ...body, version: editing.version ?? 0 },
          })
        : await this.api.invoke(create1, { body });
      if (!editing) {
        this.suggested = null;
        this.fill(null);
      }
      this.saved.emit({ practitioner, created: !editing });
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
      focusFirstInvalid(this.form, this.host.nativeElement);
    } finally {
      this.saving.set(false);
    }
  }

  protected discard(): void {
    this.fill(this.practitioner());
    this.failure.set(null);
  }

  private focusName(): void {
    afterNextRender(
      () =>
        this.host.nativeElement
          .querySelector<HTMLElement>('[formcontrolname="displayName"]')
          ?.focus(),
      { injector: this.injector },
    );
  }

  /** The request: the colour and licence number as the backend keeps them, empty fields left out. */
  private body(): PractitionerRoleRequest {
    const value = this.form.getRawValue();
    const number = value.licenseNumber.trim();
    return {
      ...(value.userId ? { userId: value.userId } : {}),
      displayName: value.displayName,
      specialty: value.specialty!,
      ...(value.licenseProvince ? { licenseProvince: value.licenseProvince } : {}),
      ...(number ? { licenseNumber: number.toUpperCase() } : {}),
      agendaColor: value.agendaColor.toUpperCase(),
    };
  }

  private fill(practitioner: PractitionerDetails | null): void {
    loadForm(this.form, {
      displayName: practitioner?.displayName ?? '',
      specialty: practitioner?.specialty ?? null,
      licenseProvince: practitioner?.licenseProvince ?? null,
      licenseNumber: practitioner?.licenseNumber ?? '',
      // The native picker only takes lower case.
      agendaColor: (practitioner?.agendaColor ?? DEFAULT_COLOR).toLowerCase(),
      userId: practitioner ? (practitioner.userId ?? null) : this.suggested,
    });
    // Once linked, the user stays (the backend answers 409 otherwise).
    if (practitioner?.userId) {
      this.form.controls.userId.disable();
    } else {
      this.form.controls.userId.enable();
    }
  }

  /**
   * A value that follows the events (value, status, touched…) of the form and its fields, as a
   * signal: `markAllAsTouched` marks each field on its own, without an event of the form.
   */
  private watch<T>(read: () => T): Signal<T> {
    const controls = Object.values(this.form.controls);
    return toSignal(merge(this.form.events, ...controls.map((c) => c.events)).pipe(map(read)), {
      initialValue: read(),
    });
  }

  /**
   * A new record for {@link newFor} waits for that user: saved before, it would have no user and
   * nobody would know, and the record of who leaves the clinic would stay active (#352).
   */
  private invitedNotRead(): ValidationErrors | null {
    const state = this.usersState();
    return state === 'ready' || !this.newFor() || this.practitioner()
      ? null
      : { [state === 'loading' ? 'userLoading' : 'userFailed']: true };
  }

  /** Chooses who the new record is for, and keeps what the user already wrote in the other fields. */
  private suggest(): void {
    const userId = this.newFor();
    if (!this.userOptions().some((option) => option.userId === userId)) {
      return;
    }
    this.suggested = userId;
    if (this.practitioner()) {
      return;
    }
    if (this.form.dirty) {
      const control = this.form.controls.userId;
      if (control.pristine) {
        control.setValue(userId);
      }
      return;
    }
    this.fill(null);
    this.focusName();
  }

  /** Every page of the clinic's users, so all who may be linked are offered. */
  protected async loadUsers(): Promise<void> {
    this.setUsersState('loading');
    try {
      const users: ClinicUserDetails[] = [];
      for (let page = 0; ; page++) {
        const result = await this.api.invoke(list3, {
          pageable: { page, size: USERS_PAGE_SIZE },
        });
        users.push(...result.content);
        if (page + 1 >= result.page.totalPages) {
          break;
        }
      }
      this.users.set(users);
      this.setUsersState('ready');
      this.suggest();
    } catch {
      this.setUsersState('failed');
    }
  }

  private setUsersState(state: 'loading' | 'ready' | 'failed'): void {
    this.usersState.set(state);
    this.form.controls.userId.updateValueAndValidity();
  }
}
