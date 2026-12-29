import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatRadioModule } from '@angular/material/radio';
import { MatSelectModule } from '@angular/material/select';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { createPatient } from '../../api/fn/patients-controller/create-patient';
import { findPatientDuplicates } from '../../api/fn/patients-controller/find-patient-duplicates';
import { getPatient } from '../../api/fn/patients-controller/get-patient';
import { updatePatient } from '../../api/fn/patients-controller/update-patient';
import { PatientDetails } from '../../api/models/patient-details';
import { PatientDuplicate } from '../../api/models/patient-duplicate';
import { PatientRequest } from '../../api/models/patient-request';
import { ActiveClinic, hasAnyRole } from '../../core/clinic/active-clinic';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { fromIsoDate, provideDates, today, toIsoDate } from '../../shared/forms/dates';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import {
  DEACTIVATED_PATIENT_EXISTS,
  SaveFailure,
  VERSION_CONFLICT,
  problemType,
  toSaveFailure,
} from '../../shared/forms/save-failure';
import { UnsavedChanges, trackUnsaved } from '../../shared/forms/unsaved-changes';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { PATIENT_ADMINS } from './patient-roles';
import { VersionConflictNotice } from './version-conflict-notice';

type Sex = NonNullable<PatientRequest['sex']>;

const SEXES: readonly Sex[] = ['FEMALE', 'MALE', 'OTHER', 'UNKNOWN'];

/** The languages offered; an empty value follows the clinic's. */
const LANGUAGES = ['es', 'ca', 'eu', 'gl', 'en', 'fr', 'de', 'it', 'pt'] as const;

/** Why the last save did not happen, beyond the fields' own errors. */
type Blocked = 'versionConflict' | 'deactivatedExists' | null;

/**
 * Creates a patient (`patient` null) or edits one, with the version the user read. Before creating
 * it asks the backend for possible duplicates: they are a warning, never a block, so a second
 * submit creates the patient anyway. A version conflict keeps what the user typed and offers to
 * load the current version; a new patient with the document of a deactivated one is explained, and
 * the administrator is told how to find it to reactivate it.
 *
 * Every field has autocomplete off: the user types another person's data, and the browser would
 * otherwise offer the user's own name, address or e-mail.
 */
@Component({
  selector: 'app-patient-form',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    FailureMessage,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatInputModule,
    MatRadioModule,
    MatSelectModule,
    ReactiveFormsModule,
    RouterLink,
    TranslocoPipe,
    VersionConflictNotice,
  ],
  providers: [provideDates()],
  templateUrl: './patient-form.html',
  styleUrl: './patient-form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientForm {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  private readonly destroyRef = inject(DestroyRef);
  private readonly unsaved = inject(UnsavedChanges, { optional: true });

  /** The patient being edited; null to create one. */
  readonly patient = input<PatientDetails | null>(null);
  /** The patient as the backend returned it: created, saved or reloaded. */
  readonly saved = output<PatientDetails>();
  readonly cancelled = output<void>();

  protected readonly sexes = SEXES;
  protected readonly languages = LANGUAGES;
  protected readonly minBirthDate = new Date(1900, 0, 1);
  protected readonly maxBirthDate = today();
  protected readonly isAdmin = computed(() => hasAnyRole(this.clinic.roles(), PATIENT_ADMINS));

  protected readonly form = new FormGroup({
    givenName: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(100)],
    }),
    familyName: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(150)],
    }),
    birthDate: new FormControl<Date | null>(null),
    sex: new FormControl<Sex>('UNKNOWN', { nonNullable: true }),
    nationalId: new FormControl('', { nonNullable: true }),
    phone: new FormControl('', { nonNullable: true }),
    email: new FormControl('', { nonNullable: true, validators: [Validators.email] }),
    addressLine: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(200)],
    }),
    postalCode: new FormControl('', { nonNullable: true }),
    city: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(100)] }),
    province: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(100)] }),
    countryCode: new FormControl('ES', {
      nonNullable: true,
      validators: [Validators.pattern(/^\s*[A-Za-z]{2}\s*$/)],
    }),
    preferredLanguage: new FormControl('', { nonNullable: true }),
  });

  private readonly track = trackUnsaved(this.form);

  protected readonly saving = signal(false);
  protected readonly reloading = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly blocked = signal<Blocked>(null);
  /** Possible duplicates of the new patient, already shown once: the next submit creates it. */
  protected readonly duplicates = signal<readonly PatientDuplicate[] | null>(null);

  constructor() {
    // A new patient to edit (or none) puts its values in the form.
    effect(() => {
      const patient = this.patient();
      untracked(() => this.fill(patient));
    });
  }

  protected async submit(): Promise<void> {
    if (this.saving()) {
      return;
    }
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      focusFirstInvalid(this.form, this.host.nativeElement);
      return;
    }
    this.failure.set(null);
    this.blocked.set(null);
    this.saving.set(true);
    try {
      const patient = this.patient();
      if (patient === null && this.duplicates() === null) {
        const found = await this.api.invoke(findPatientDuplicates, { body: this.duplicateCheck() });
        if (found.length > 0) {
          // A warning only: the user reads it and submits again to create the patient.
          this.duplicates.set(found);
          return;
        }
        // Nobody is created once the user has left without saving.
        if (this.destroyRef.destroyed || (await this.unsaved?.stays()) === false) {
          return;
        }
      }
      const result = await this.track(
        patient === null
          ? this.api.invoke(createPatient, { body: this.request() })
          : this.api.invoke(updatePatient, {
              id: patient.id ?? '',
              body: { ...this.request(), version: patient.version ?? 0 },
            }),
        this.form,
      );
      this.form.markAsPristine();
      this.saved.emit(result);
    } catch (error) {
      this.react(error);
    } finally {
      this.saving.set(false);
    }
  }

  /** Loads the current version of the patient, after the user agrees to lose their changes. */
  protected async reload(): Promise<void> {
    const patient = this.patient();
    if (patient === null) {
      return;
    }
    const confirmed = await confirm(this.dialog, {
      titleKey: 'patients.conflict.confirm.title',
      messageKey: 'patients.conflict.confirm.message',
      confirmKey: 'patients.conflict.confirm.confirm',
    });
    if (!confirmed) {
      return;
    }
    this.reloading.set(true);
    try {
      const current = await this.api.invoke(getPatient, { id: patient.id ?? '' });
      this.blocked.set(null);
      this.failure.set(null);
      this.saved.emit(current);
      // The parent passes it back as `patient`, which fills the form; fill it now too in case
      // the parent keeps the same object.
      this.fill(current);
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
    } finally {
      this.reloading.set(false);
    }
  }

  /** Changing a name, the birth date or the document asks for duplicates again. */
  protected identityChanged(): void {
    this.duplicates.set(null);
  }

  private react(error: unknown): void {
    const type = problemType(error);
    if (type === VERSION_CONFLICT) {
      this.blocked.set('versionConflict');
    } else if (type === DEACTIVATED_PATIENT_EXISTS) {
      this.blocked.set('deactivatedExists');
    } else {
      this.failure.set(toSaveFailure(this.form, error));
      if (this.form.invalid) {
        focusFirstInvalid(this.form, this.host.nativeElement);
      }
    }
  }

  private fill(patient: PatientDetails | null): void {
    loadForm(this.form, {
      givenName: patient?.givenName ?? '',
      familyName: patient?.familyName ?? '',
      birthDate: patient?.birthDate ? fromIsoDate(patient.birthDate) : null,
      sex: patient?.sex ?? 'UNKNOWN',
      nationalId: patient?.nationalId ?? '',
      phone: patient?.phone ?? '',
      email: patient?.email ?? '',
      addressLine: patient?.addressLine ?? '',
      postalCode: patient?.postalCode ?? '',
      city: patient?.city ?? '',
      province: patient?.province ?? '',
      countryCode: patient ? (patient.countryCode ?? '') : 'ES',
      preferredLanguage: patient?.preferredLanguage ?? '',
    });
    this.duplicates.set(null);
    this.blocked.set(null);
    this.failure.set(null);
  }

  /** The values typed, trimmed; an empty optional field is left out (the backend stores none). */
  private request(): PatientRequest {
    const value = this.form.getRawValue();
    const optional = (text: string) => text.trim() || undefined;
    return {
      givenName: value.givenName.trim(),
      familyName: value.familyName.trim(),
      birthDate: value.birthDate ? toIsoDate(value.birthDate) : undefined,
      sex: value.sex,
      nationalId: optional(value.nationalId),
      phone: optional(value.phone),
      email: optional(value.email),
      addressLine: optional(value.addressLine),
      postalCode: optional(value.postalCode),
      city: optional(value.city),
      province: optional(value.province),
      countryCode: optional(value.countryCode)?.toUpperCase(),
      preferredLanguage: optional(value.preferredLanguage),
    };
  }

  private duplicateCheck() {
    const request = this.request();
    return {
      givenName: request.givenName,
      familyName: request.familyName,
      birthDate: request.birthDate,
      nationalId: request.nationalId,
    };
  }
}
