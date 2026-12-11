import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { exportPatient } from '../../api/fn/patient-export-controller/export-patient';
import { searchPatients } from '../../api/fn/patients-controller/search-patients';
import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { PatientSummary } from '../../api/models/patient-summary';
import { ActiveClinic, ClinicRole, hasAnyRole } from '../../core/clinic/active-clinic';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { download } from '../../shared/files/download';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';

/** As the backend's guard on the export: ADMIN_CLINICA and, besides, a clinical role. */
const CLINICAL_ROLES: readonly ClinicRole[] = ['ODONTOLOGO', 'HIGIENISTA'];

/** How many patients a search shows: enough to find one by name, never a list of the clinic. */
const RESULTS = 10;

/**
 * Exports everything the clinic keeps about one patient (right of access, M04-T05), as the JSON
 * file the backend builds. Only an administrator who also has a clinical role may do it, as the
 * backend checks too; any other administrator reads why. The patient is found by name or record
 * number, never listed. The export is confirmed first, warning that the file holds health data and
 * must reach the patient through a secure channel; the file is handed straight to the browser to
 * save, and nothing of it is kept in the page.
 */
@Component({
  selector: 'app-patient-export',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    FailureMessage,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  templateUrl: './patient-export.html',
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientExport {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);
  private readonly transloco = inject(TranslocoService);

  protected readonly canExport = computed(
    () =>
      hasAnyRole(this.clinic.roles(), ['ADMIN_CLINICA']) &&
      hasAnyRole(this.clinic.roles(), CLINICAL_ROLES),
  );

  protected readonly form = new FormGroup({
    query: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(100)],
    }),
  });

  protected readonly searching = signal(false);
  /** null until the first search. */
  protected readonly results = signal<readonly PatientSummary[] | null>(null);
  protected readonly exporting = signal<string | null>(null);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly exported = signal<number | null>(null);

  protected async search(): Promise<void> {
    this.form.markAllAsTouched();
    const query = this.form.controls.query.value.trim();
    if (!query) {
      this.form.controls.query.setErrors({ required: true });
      return;
    }
    this.searching.set(true);
    this.failure.set(null);
    this.exported.set(null);
    try {
      const page = await this.api.invoke(searchPatients, {
        pageable: { page: 0, size: RESULTS },
        body: criteria(query),
      });
      this.results.set(page.content ?? []);
    } catch (error) {
      this.results.set(null);
      this.failure.set(toActionFailure(error));
    } finally {
      this.searching.set(false);
    }
  }

  protected name(patient: PatientSummary): string {
    return [patient.givenName, patient.familyName].filter(Boolean).join(' ');
  }

  protected async export(patient: PatientSummary): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'privacy.export.confirm.title',
      messageKey: 'privacy.export.confirm.message',
      messageParams: { name: this.name(patient), record: patient.recordNumber },
      confirmKey: 'privacy.export.confirm.action',
    });
    if (!confirmed) {
      return;
    }
    this.exporting.set(patient.id ?? null);
    this.failure.set(null);
    this.exported.set(null);
    try {
      const document = await this.api.invoke(exportPatient, { patientId: patient.id! });
      // Named like the backend names it: by the record number, never by the patient's name.
      download(
        new Blob([JSON.stringify(document, null, 2)], { type: 'application/json' }),
        this.transloco.translate('privacy.export.fileName', { record: patient.recordNumber }),
      );
      this.exported.set(patient.recordNumber ?? 0);
    } catch (error) {
      this.failure.set(toActionFailure(error));
    } finally {
      this.exporting.set(null);
    }
  }
}

/** A number is a record number; anything else, a name. Deactivated patients keep the right too. */
function criteria(query: string): PatientSearchRequest {
  return /^\d+$/.test(query)
    ? { recordNumber: Number(query), status: 'ALL' }
    : { name: query, status: 'ALL' };
}
