import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { addAllergy } from '../../api/fn/patient-clinical-controller/add-allergy';
import { confirmNoKnownAllergies } from '../../api/fn/patient-clinical-controller/confirm-no-known-allergies';
import { updateAllergy } from '../../api/fn/patient-clinical-controller/update-allergy';
import { withdrawAllergy } from '../../api/fn/patient-clinical-controller/withdraw-allergy';
import { AllergyDetails } from '../../api/models/allergy-details';
import { AllergyWithdrawalRequest } from '../../api/models/allergy-withdrawal-request';
import { PatientClinicalDetails } from '../../api/models/patient-clinical-details';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { askReason } from '../../shared/dialogs/reason-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import {
  SaveFailure,
  VERSION_CONFLICT,
  problemType,
  toActionFailure,
  toSaveFailure,
} from '../../shared/forms/save-failure';
import { changesWhile, trackUnsaved } from '../../shared/forms/unsaved-changes';
import { VersionConflictNotice } from './version-conflict-notice';

type Severity = NonNullable<AllergyDetails['severity']>;
type WithdrawalReason = AllergyWithdrawalRequest['reason'];

const SEVERITIES: readonly Severity[] = ['SEVERE', 'MODERATE', 'MILD', 'UNKNOWN'];
const WITHDRAWAL_REASONS: readonly WithdrawalReason[] = ['ENTERED_IN_ERROR', 'RESOLVED', 'REFUTED'];

/** The backend's limits. */
const MAX_SUBSTANCE = 200;
const MAX_NOTES = 2000;

/**
 * The patient's allergies in use: add one, change its severity or notes (the substance is fixed:
 * a different substance is a different allergy), withdraw it with a reason, and confirm «sin
 * alergias conocidas» when there are none. Withdrawing and confirming ask first. After each change
 * the record loads the clinical data again, so the header alert follows.
 */
@Component({
  selector: 'app-allergy-list',
  imports: [
    ControlError,
    DatePipe,
    FailureMessage,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
    VersionConflictNotice,
  ],
  templateUrl: './allergy-list.html',
  styleUrl: './allergy-list.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AllergyList {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly patientId = input.required<string>();
  readonly clinical = input<PatientClinicalDetails | null>(null);
  /** Something changed, or the user agreed to reload: the record loads the clinical data again. */
  readonly changed = output<void>();

  protected readonly severities = SEVERITIES;
  protected readonly maxSubstance = MAX_SUBSTANCE;
  protected readonly maxNotes = MAX_NOTES;

  protected readonly allergies = computed(() => this.clinical()?.allergies ?? []);
  protected readonly status = computed(() => this.clinical()?.allergyStatus ?? 'UNKNOWN');
  protected readonly confirmedAt = computed(
    () => this.clinical()?.medicalHistory?.noKnownAllergiesConfirmedAt,
  );

  protected readonly addForm = new FormGroup({
    substance: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(MAX_SUBSTANCE)],
    }),
    severity: new FormControl<Severity>('UNKNOWN', { nonNullable: true }),
    notes: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(MAX_NOTES)],
    }),
  });

  /** The allergy whose severity or notes are being changed. */
  protected readonly editing = signal<AllergyDetails | null>(null);
  protected readonly editForm = new FormGroup({
    severity: new FormControl<Severity>('UNKNOWN', { nonNullable: true }),
    notes: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(MAX_NOTES)],
    }),
  });

  /** Closing the form of an allergy discards what it had. */
  private readonly edition = changesWhile(() => this.editing() !== null && this.editForm.dirty);
  private readonly track = trackUnsaved(this.addForm, this.edition);

  protected readonly busy = signal(false);
  protected readonly conflict = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The last change done, announced to screen readers (a translation key and its parameters). */
  protected readonly outcome = signal<{ key: string; params?: Record<string, unknown> } | null>(
    null,
  );

  protected async add(): Promise<void> {
    if (this.busy()) {
      return;
    }
    if (this.addForm.invalid) {
      this.addForm.markAllAsTouched();
      focusFirstInvalid(this.addForm, this.host.nativeElement.querySelector('.allergy-add')!);
      return;
    }
    const value = this.addForm.getRawValue();
    await this.run(this.addForm, async () => {
      await this.track(
        this.api.invoke(addAllergy, {
          patientId: this.patientId(),
          body: {
            substance: value.substance.trim(),
            severity: value.severity,
            notes: value.notes.trim() || undefined,
          },
        }),
        this.addForm,
      );
      this.addForm.reset();
      this.outcome.set({ key: 'patients.clinical.allergies.added' });
    });
  }

  protected edit(allergy: AllergyDetails): void {
    this.outcome.set(null);
    this.failure.set(null);
    this.conflict.set(false);
    loadForm(this.editForm, {
      severity: allergy.severity ?? 'UNKNOWN',
      notes: allergy.notes ?? '',
    });
    this.editing.set(allergy);
  }

  protected async saveEdit(): Promise<void> {
    const allergy = this.editing();
    if (allergy === null || this.busy()) {
      return;
    }
    if (this.editForm.invalid) {
      this.editForm.markAllAsTouched();
      return;
    }
    const value = this.editForm.getRawValue();
    await this.run(this.editForm, async () => {
      await this.track(
        this.api.invoke(updateAllergy, {
          patientId: this.patientId(),
          allergyId: allergy.id ?? '',
          body: {
            severity: value.severity,
            notes: value.notes.trim() || undefined,
            version: allergy.version ?? 0,
          },
        }),
        this.edition,
      );
      this.editing.set(null);
      this.outcome.set({ key: 'patients.clinical.allergies.updated' });
    });
  }

  protected async withdraw(allergy: AllergyDetails): Promise<void> {
    const reason = await askReason(this.dialog, {
      titleKey: 'patients.clinical.allergies.withdrawal.title',
      messageKey: 'patients.clinical.allergies.withdrawal.message',
      messageParams: { substance: allergy.substance },
      reasons: WITHDRAWAL_REASONS,
      reasonKeyPrefix: 'patients.clinical.allergies.withdrawal.reasons.',
      confirmKey: 'patients.clinical.allergies.withdrawal.confirm',
    });
    if (reason === null) {
      return;
    }
    await this.run(null, async () => {
      await this.track(
        this.api.invoke(withdrawAllergy, {
          patientId: this.patientId(),
          allergyId: allergy.id ?? '',
          body: { reason, version: allergy.version ?? 0 },
        }),
      );
      if (this.editing()?.id === allergy.id) {
        this.editing.set(null);
      }
      this.outcome.set({ key: 'patients.clinical.allergies.withdrawn' });
    });
  }

  protected async confirmNone(): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'patients.clinical.allergies.none.title',
      messageKey: 'patients.clinical.allergies.none.message',
      confirmKey: 'patients.clinical.allergies.none.confirm',
    });
    if (!confirmed) {
      return;
    }
    await this.run(null, async () => {
      await this.track(this.api.invoke(confirmNoKnownAllergies, { patientId: this.patientId() }));
      this.outcome.set({ key: 'patients.clinical.allergies.none.done' });
    });
  }

  /** Loads the current allergies after a conflict, once the user agrees to lose the change. */
  protected async reload(): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'patients.conflict.confirm.title',
      messageKey: 'patients.conflict.confirm.message',
      confirmKey: 'patients.conflict.confirm.confirm',
    });
    if (!confirmed) {
      return;
    }
    this.conflict.set(false);
    this.editing.set(null);
    this.changed.emit();
  }

  /** Runs a change; on success the record reloads the clinical data. */
  private async run(form: FormGroup | null, change: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.failure.set(null);
    this.conflict.set(false);
    this.outcome.set(null);
    try {
      await change();
      this.changed.emit();
    } catch (error) {
      if (problemType(error) === VERSION_CONFLICT) {
        this.conflict.set(true);
      } else {
        this.failure.set(form ? toSaveFailure(form, error) : toActionFailure(error));
      }
    } finally {
      this.busy.set(false);
    }
  }
}
