import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { saveMedicalHistory } from '../../api/fn/patient-clinical-controller/save-medical-history';
import { MedicalHistoryDetails } from '../../api/models/medical-history-details';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import {
  SaveFailure,
  VERSION_CONFLICT,
  problemType,
  toSaveFailure,
} from '../../shared/forms/save-failure';
import { trackUnsaved } from '../../shared/forms/unsaved-changes';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSpan } from '../../shared/layout/form-span';
import { VersionConflictNotice } from './version-conflict-notice';

/** The backend's limit for each text of the medical history. */
const MAX_TEXT = 4000;

/**
 * The patient's medical history: conditions, medications and notes, saved with the version read
 * (none the first time). New data from the record (after an allergy changes, say) fills the form
 * only while the user has not typed anything, so it never overwrites what they are writing. A
 * version conflict keeps the text and reloads only after the user agrees to lose it.
 */
@Component({
  selector: 'app-medical-history-form',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    FailureMessage,
    FormGrid,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    ReactiveFormsModule,
    TranslocoPipe,
    VersionConflictNotice,
  ],
  template: `
    <form
      class="medical-history"
      novalidate
      [attr.aria-labelledby]="'medical-history-title'"
      [formGroup]="form"
      (ngSubmit)="submit()"
    >
      <h2 id="medical-history-title">{{ 'patients.clinical.history.title' | transloco }}</h2>
      <app-form-grid>
        <mat-form-field span="full">
          <mat-label>{{ 'patients.clinical.history.conditions' | transloco }}</mat-label>
          <textarea
            matInput
            rows="3"
            formControlName="conditions"
            autocomplete="off"
            [maxlength]="maxText"
          ></textarea>
          <mat-error><app-control-error [control]="form.controls.conditions" /></mat-error>
        </mat-form-field>
        <mat-form-field span="full">
          <mat-label>{{ 'patients.clinical.history.medications' | transloco }}</mat-label>
          <textarea
            matInput
            rows="3"
            formControlName="medications"
            autocomplete="off"
            [maxlength]="maxText"
          ></textarea>
          <mat-error><app-control-error [control]="form.controls.medications" /></mat-error>
        </mat-form-field>
        <mat-form-field span="full">
          <mat-label>{{ 'patients.clinical.history.notes' | transloco }}</mat-label>
          <textarea
            matInput
            rows="3"
            formControlName="notes"
            autocomplete="off"
            [maxlength]="maxText"
          ></textarea>
          <mat-error><app-control-error [control]="form.controls.notes" /></mat-error>
        </mat-form-field>
      </app-form-grid>
      @if (conflict()) {
        <app-version-conflict-notice [reloading]="reloading()" (reload)="reload()" />
      }
      <app-failure-message [failure]="failure()" />
      <!-- The confirmation is a notice whose live region is always in the page, empty until the
           history is saved, so that the screen readers announce it. -->
      <app-alert kind="success">
        @if (savedNow()) {
          {{ 'patients.clinical.history.saved' | transloco }}
        }
      </app-alert>
      <app-action-bar>
        <button mat-flat-button type="submit" [disabled]="saving() || reloading()">
          {{ (saving() ? 'forms.saving' : 'patients.clinical.history.save') | transloco }}
        </button>
      </app-action-bar>
    </form>
  `,
  styles: `
    :host {
      display: block;
    }

    .medical-history h2 {
      margin: 0 0 var(--ds-space-4);
      font: var(--ds-font-section-title);
    }

    // The fields, then the notices that follow them.
    .medical-history app-form-grid {
      margin-block-end: var(--ds-space-4);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class MedicalHistoryForm {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly patientId = input.required<string>();
  /** The current history; null or undefined if nobody has written one yet. */
  readonly history = input<MedicalHistoryDetails | null | undefined>(null);
  /** Saved, or the user agreed to reload: the record loads the clinical data again. */
  readonly changed = output<void>();

  protected readonly maxText = MAX_TEXT;

  protected readonly form = new FormGroup({
    conditions: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(MAX_TEXT)],
    }),
    medications: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(MAX_TEXT)],
    }),
    notes: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(MAX_TEXT)] }),
  });

  private readonly track = trackUnsaved(this.form);

  protected readonly saving = signal(false);
  protected readonly reloading = signal(false);
  protected readonly conflict = signal(false);
  protected readonly savedNow = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The version the user is editing, kept apart from the input so a refresh does not move it. */
  private version: number | undefined;
  /** The user agreed to load the current version: the next history replaces what was typed. */
  private replaceTyped = false;

  constructor() {
    effect(() => {
      const history = this.history();
      untracked(() => {
        if (this.form.pristine || this.replaceTyped) {
          this.fill(history);
        }
      });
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
    this.conflict.set(false);
    this.savedNow.set(false);
    this.saving.set(true);
    try {
      const value = this.form.getRawValue();
      const text = (typed: string) => typed.trim() || undefined;
      const saved = await this.track(
        this.api.invoke(saveMedicalHistory, {
          patientId: this.patientId(),
          body: {
            conditions: text(value.conditions),
            medications: text(value.medications),
            notes: text(value.notes),
            version: this.version,
          },
        }),
        this.form,
      );
      this.version = saved.version;
      this.form.markAsPristine();
      this.savedNow.set(true);
      this.changed.emit();
    } catch (error) {
      if (problemType(error) === VERSION_CONFLICT) {
        this.conflict.set(true);
      } else {
        this.failure.set(toSaveFailure(this.form, error));
        if (this.form.invalid) {
          focusFirstInvalid(this.form, this.host.nativeElement);
        }
      }
    } finally {
      this.saving.set(false);
    }
  }

  protected async reload(): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'patients.conflict.confirm.title',
      messageKey: 'patients.conflict.confirm.message',
      confirmKey: 'patients.conflict.confirm.confirm',
    });
    if (!confirmed) {
      return;
    }
    this.replaceTyped = true;
    this.reloading.set(true);
    this.changed.emit();
  }

  private fill(history: MedicalHistoryDetails | null | undefined): void {
    this.replaceTyped = false;
    this.reloading.set(false);
    this.version = history?.version;
    this.conflict.set(false);
    this.failure.set(null);
    loadForm(this.form, {
      conditions: history?.conditions ?? '',
      medications: history?.medications ?? '',
      notes: history?.notes ?? '',
    });
  }
}
