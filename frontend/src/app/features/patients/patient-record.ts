import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatTabsModule } from '@angular/material/tabs';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { getPatientClinicalData } from '../../api/fn/patient-clinical-controller/get-patient-clinical-data';
import { deactivatePatient } from '../../api/fn/patients-controller/deactivate-patient';
import { getPatient } from '../../api/fn/patients-controller/get-patient';
import { getPatientPendingAppointments } from '../../api/fn/patients-controller/get-patient-pending-appointments';
import { reactivatePatient } from '../../api/fn/patients-controller/reactivate-patient';
import { PatientClinicalDetails } from '../../api/models/patient-clinical-details';
import { PatientDeactivationRequest } from '../../api/models/patient-deactivation-request';
import { PatientDetails } from '../../api/models/patient-details';
import { PatientReactivationRequest } from '../../api/models/patient-reactivation-request';
import { ActiveClinic, hasAnyRole } from '../../core/clinic/active-clinic';
import { askReason } from '../../shared/dialogs/reason-dialog';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, problemType, toActionFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { DetailGrid } from '../../shared/layout/detail-grid';
import { DetailItem } from '../../shared/layout/detail-item';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { AllergyAlert } from './allergy-alert';
import { AllergyList } from './allergy-list';
import { ClinicalChanges } from './clinical-changes';
import { DocumentsTab } from '../documents/documents-tab';
import { ConsentsTab } from './consents-tab';
import { LegalHoldsTab } from './legal-holds-tab';
import { LoadState, failedState } from '../../shared/state/load-state';
import { MedicalHistoryForm } from './medical-history-form';
import { PatientForm } from './patient-form';
import {
  CLINICAL_ROLES,
  PATIENT_ADMINS,
  PATIENT_DEACTIVATORS,
  PATIENT_EDITORS,
} from './patient-roles';
import {
  APPOINTMENTS_CHANGED,
  APPOINTMENT_UNDER_WAY,
  AppointmentMoment,
  deactivationNotices,
  momentsOf,
  warnedOf,
} from './pending-appointments';
import { TabState } from '../../shared/state/tab-state';

type DeactivationReason = PatientDeactivationRequest['reason'];
type ReactivationReason = PatientReactivationRequest['reason'];

const DEACTIVATION_REASONS: readonly DeactivationReason[] = [
  'DUPLICATE',
  'ENTERED_IN_ERROR',
  'TRANSFERRED',
  'DECEASED',
  'PATIENT_REQUEST',
  'NO_LONGER_ATTENDING',
];

const REACTIVATION_REASONS: readonly ReactivationReason[] = [
  'DEACTIVATED_IN_ERROR',
  'PATIENT_RETURNED',
];

/** Sections of the record that later tasks fill in; shown disabled so the layout is stable. */
const UPCOMING_TABS = ['appointments', 'odontogram', 'carePlans'] as const;

/**
 * The patient's record (`/pacientes/:id`), a «ficha» page of DESIGN.md «Maquetación»: the header
 * (breadcrumbs, name, key data, status and actions), the strip of alerts with the allergy alert,
 * and one tab per section, each with its own loading, empty, failed and forbidden states. The URL
 * has the id and nothing else; the way back to the list is the breadcrumb, and the list keeps its
 * own search in memory (`PatientSearchState`). The sections depend on the role: the medical
 * history and the allergies, and the alert, only for the clinical roles, and the legal holds only
 * for ADMIN_CLINICA; the backend refuses the rest anyway.
 */
@Component({
  selector: 'app-patient-record',
  imports: [
    Alert,
    AllergyAlert,
    AllergyList,
    ClinicalChanges,
    ConsentsTab,
    DocumentsTab,
    DatePipe,
    DetailGrid,
    DetailItem,
    FailureMessage,
    LegalHoldsTab,
    MatButtonModule,
    MatTabsModule,
    MedicalHistoryForm,
    Page,
    PageHeader,
    PatientForm,
    RouterLink,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './patient-record.html',
  styleUrl: './patient-record.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientRecord {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);

  protected readonly upcomingTabs = UPCOMING_TABS;

  protected readonly patient = signal<PatientDetails | null>(null);
  protected readonly patientState = signal<LoadState>('loading');
  protected readonly clinical = signal<PatientClinicalDetails | null>(null);
  protected readonly clinicalState = signal<LoadState>('loading');
  /** Counts the changes to the clinical data, so the history of changes follows them. */
  protected readonly clinicalRevision = signal(0);

  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  /** The last action done, announced to screen readers (a translation key). */
  protected readonly outcome = signal<string | null>(null);
  protected readonly actionFailure = signal<SaveFailure | null>(null);
  /** When the appointments that refuse the deactivation are. */
  protected readonly underWay = signal<readonly AppointmentMoment[]>([]);

  private readonly roles = this.clinic.roles;
  protected readonly isClinical = computed(() => hasAnyRole(this.roles(), CLINICAL_ROLES));
  protected readonly isAdmin = computed(() => hasAnyRole(this.roles(), PATIENT_ADMINS));
  protected readonly deactivated = computed(() => !!this.patient()?.deactivatedAt);
  protected readonly canEdit = computed(
    () => hasAnyRole(this.roles(), PATIENT_EDITORS) && !this.deactivated(),
  );
  protected readonly canDeactivate = computed(
    () => hasAnyRole(this.roles(), PATIENT_DEACTIVATORS) && !this.deactivated(),
  );
  protected readonly canReactivate = computed(() => this.isAdmin() && this.deactivated());

  private id = '';
  private deactivating = false;

  constructor() {
    inject(ActivatedRoute)
      .paramMap.pipe(takeUntilDestroyed())
      .subscribe((params) => {
        this.id = params.get('id') ?? '';
        this.editing.set(false);
        this.outcome.set(null);
        this.actionFailure.set(null);
        this.underWay.set([]);
        void this.loadPatient();
        void this.loadClinical();
      });
  }

  protected async loadPatient(): Promise<void> {
    this.patientState.set('loading');
    try {
      this.patient.set(await this.api.invoke(getPatient, { id: this.id }));
      this.patientState.set('ready');
    } catch (error) {
      this.patient.set(null);
      this.patientState.set(failedState(error));
    }
  }

  /** The medical history and the allergies: only the clinical roles ask for them. */
  protected async loadClinical(): Promise<void> {
    if (!this.isClinical()) {
      return;
    }
    this.clinicalState.set('loading');
    try {
      this.clinical.set(await this.api.invoke(getPatientClinicalData, { patientId: this.id }));
      this.clinicalState.set('ready');
    } catch (error) {
      this.clinical.set(null);
      this.clinicalState.set(failedState(error));
    }
  }

  /**
   * Loads the clinical data again after a change, without going through «loading»: the tab keeps
   * its content, and what the user is typing in another section of it.
   */
  protected async refreshClinical(): Promise<void> {
    try {
      this.clinical.set(await this.api.invoke(getPatientClinicalData, { patientId: this.id }));
      this.clinicalState.set('ready');
      this.clinicalRevision.update((revision) => revision + 1);
    } catch (error) {
      this.clinicalState.set(failedState(error));
    }
  }

  protected edit(): void {
    this.outcome.set(null);
    this.editing.set(true);
  }

  protected saved(patient: PatientDetails): void {
    this.patient.set(patient);
    this.editing.set(false);
    this.outcome.set('patients.record.saved');
  }

  /**
   * Warns of the patient's appointments and deactivates them, which cancels the ones to come. If
   * they changed since the warning, the server cancels nothing and this warns again. One under way
   * refuses it: the strip of alerts says when it is.
   */
  protected async deactivate(): Promise<void> {
    // The button stays enabled while this asks: a disabled one would lose the focus that the
    // dialog gives back.
    if (this.deactivating) {
      return;
    }
    this.deactivating = true;
    this.outcome.set(null);
    this.actionFailure.set(null);
    this.underWay.set([]);
    const id = this.id;
    try {
      await this.confirmDeactivation(id);
    } catch (error) {
      if (this.id === id) {
        this.actionFailure.set(toActionFailure(error));
      }
    } finally {
      this.busy.set(false);
      this.deactivating = false;
    }
  }

  /** The router reuses this screen for another record: what arrives late never lands on it. */
  private async confirmDeactivation(id: string): Promise<void> {
    let reason: DeactivationReason | null = null;
    let changed = false;
    for (;;) {
      const pending = await this.api.invoke(getPatientPendingAppointments, { id });
      if (this.id !== id) {
        return;
      }
      if (pending.underWay?.length) {
        this.underWay.set(momentsOf(pending.underWay, pending.timeZone));
        return;
      }
      reason = await askReason<DeactivationReason>(this.dialog, {
        titleKey: 'patients.deactivation.title',
        messageKey: 'patients.deactivation.message',
        notices: deactivationNotices(pending, changed),
        reasons: DEACTIVATION_REASONS,
        initialReason: reason ?? undefined,
        reasonKeyPrefix: 'patients.deactivation.reasons.',
        confirmKey: 'patients.deactivation.confirm',
      });
      if (reason === null) {
        return;
      }
      this.busy.set(true);
      try {
        await this.api.invoke(deactivatePatient, {
          id,
          body: { reason, appointments: warnedOf(pending) },
        });
        break;
      } catch (error) {
        const type = problemType(error);
        if (type !== APPOINTMENTS_CHANGED && type !== APPOINTMENT_UNDER_WAY) {
          throw error;
        }
        changed = true;
        this.busy.set(false);
      }
    }
    if (this.id !== id) {
      return;
    }
    // Only an administrator still sees a deactivated patient (with the reason); for anyone else
    // the record stays on screen, marked as deactivated.
    const deactivated = this.isAdmin()
      ? await this.api.invoke(getPatient, { id })
      : { ...this.patient(), deactivatedAt: new Date().toISOString() };
    if (this.id !== id) {
      return;
    }
    this.patient.set(deactivated);
    this.editing.set(false);
    this.outcome.set('patients.record.deactivated');
  }

  protected async reactivate(): Promise<void> {
    const id = this.id;
    const reason = await askReason(this.dialog, {
      titleKey: 'patients.reactivation.title',
      messageKey: 'patients.reactivation.message',
      reasons: REACTIVATION_REASONS,
      reasonKeyPrefix: 'patients.reactivation.reasons.',
      confirmKey: 'patients.reactivation.confirm',
    });
    if (reason === null || this.id !== id) {
      return;
    }
    await this.act(async () => {
      const reactivated = await this.api.invoke(reactivatePatient, { id, body: { reason } });
      if (this.id !== id) {
        return;
      }
      this.patient.set(reactivated);
      this.outcome.set('patients.record.reactivated');
    });
  }

  private async act(action: () => Promise<void>): Promise<void> {
    const id = this.id;
    this.busy.set(true);
    this.outcome.set(null);
    this.actionFailure.set(null);
    try {
      await action();
    } catch (error) {
      if (this.id === id) {
        this.actionFailure.set(toActionFailure(error));
      }
    } finally {
      this.busy.set(false);
    }
  }
}
