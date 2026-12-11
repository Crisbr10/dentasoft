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
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { correctFiscalData } from '../../api/fn/clinic-administration-controller/correct-fiscal-data';
import { PlatformClinicDetails } from '../../api/models/platform-clinic-details';
import { FormActions } from '../../shared/forms/form-actions';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { normalizeTaxId, spanishTaxId } from '../../shared/forms/tax-id';
import { ControlError } from '../../shared/forms/control-error';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { CLINIC_NAME_MAX } from './new-clinic-form';

/**
 * Corrects a clinic's legal name and tax id (PUT /api/v1/platform/clinics/{id}/fiscal-data, M01-T11),
 * with the version the user saw: if someone changed the clinic meanwhile, the backend answers 409
 * and the form shows its explanation. The clinic only sees these data; the platform corrects them.
 */
@Component({
  selector: 'app-fiscal-data-form',
  imports: [
    Alert,
    ControlError,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatFormFieldModule,
    MatInputModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <app-form-section [level]="4" [title]="'platform.fiscal.title' | transloco">
      <form [attr.aria-label]="'platform.fiscal.title' | transloco" [formGroup]="form">
        <app-form-grid>
          <mat-form-field span="m">
            <mat-label>{{ 'platform.fields.legalName' | transloco }}</mat-label>
            <input matInput formControlName="legalName" autocomplete="off" required />
            <mat-error><app-control-error [control]="form.controls.legalName" /></mat-error>
          </mat-form-field>
          <mat-form-field span="s">
            <mat-label>{{ 'platform.fields.taxId' | transloco }}</mat-label>
            <input
              matInput
              formControlName="taxId"
              autocomplete="off"
              spellcheck="false"
              [attr.autocapitalize]="'characters'"
              required
            />
            <mat-error><app-control-error [control]="form.controls.taxId" /></mat-error>
          </mat-form-field>
        </app-form-grid>
        <app-form-actions
          [form]="form"
          [saving]="saving()"
          [failure]="failure()"
          (save)="save()"
          (discard)="discard()"
        />
      </form>
      <app-alert kind="success">
        @if (saved()) {
          {{ 'platform.fiscal.saved' | transloco }}
        }
      </app-alert>
    </app-form-section>
  `,
  styleUrl: './platform-form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FiscalDataForm {
  private readonly api = inject(Api);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly clinic = input.required<PlatformClinicDetails>();
  /** The clinic with the corrected data and its new version. */
  readonly changed = output<PlatformClinicDetails>();

  protected readonly form = new FormGroup({
    legalName: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(CLINIC_NAME_MAX)],
    }),
    taxId: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, spanishTaxId],
    }),
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly saved = signal(false);

  constructor() {
    // Another clinic, or a new version of this one: the form shows its current data.
    effect(() => {
      const clinic = this.clinic();
      untracked(() => {
        loadForm(this.form, { legalName: clinic.legalName ?? '', taxId: clinic.taxId ?? '' });
        this.failure.set(null);
      });
    });
  }

  protected async save(): Promise<void> {
    this.saved.set(false);
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      this.failure.set({ kind: 'validation' });
      focusFirstInvalid(this.form, this.host.nativeElement);
      return;
    }
    const clinic = this.clinic();
    const { legalName, taxId } = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    try {
      const corrected = await this.api.invoke(correctFiscalData, {
        id: clinic.id ?? '',
        body: { legalName, taxId: normalizeTaxId(taxId), version: clinic.version ?? 0 },
      });
      this.changed.emit(corrected);
      this.saved.set(true);
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
      focusFirstInvalid(this.form, this.host.nativeElement);
    } finally {
      this.saving.set(false);
    }
  }

  protected discard(): void {
    const clinic = this.clinic();
    loadForm(this.form, { legalName: clinic.legalName ?? '', taxId: clinic.taxId ?? '' });
    this.failure.set(null);
  }
}
