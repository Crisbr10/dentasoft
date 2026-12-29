import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  DestroyRef,
  computed,
  inject,
  signal,
  viewChildren,
} from '@angular/core';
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
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { UnsavedSection } from '../../shared/forms/unsaved-section';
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
import { LeftAppointments } from './left-appointments';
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

function isLazy(tab: TabKey): tab is LazyTab {
  return tab !== 'details' && tab !== 'clinical';
}

/** Sections of the record that later tasks fill in; shown disabled so the layout is stable. */
const UPCOMING_TABS = ['appointments', 'odontogram', 'carePlans'] as const;

type TabKey = 'details' | 'clinical' | LazyTab;
/** Drawn when the user opens them, each time anew. */
type LazyTab = 'consents' | 'documents' | 'legalHolds';

/**
 * The patient's record (`/pacientes/:id`), a «ficha» page of DESIGN.md «Maquetación»: the header
 * (breadcrumbs, name, key data, status and actions), the strip of alerts with the allergy alert,
 * and one tab per section, each with its own loading, empty, failed and forbidden states. The URL
 * has the id and nothing else; the way back to the list is the breadcrumb, and the list keeps its
 * own search in memory (`PatientSearchState`). The sections depend on the role: the medical
 * history and the allergies, and the alert, only for the clinical roles, and the legal holds only
 * for ADMIN_CLINICA; the backend refuses the rest anyway.
 *
 * The backend gives nobody the clinical data of a deactivated patient (#302). That is a rule, not a
 * failure, so they are only asked for once the patient is known to be active. Otherwise the strip
 * and the tab say that they are unavailable, never anything that reads as «no allergies».
 *
 * The router reuses this screen when only the patient of the address changes. Nothing of one
 * patient may show on the record of another (#293), so each change is a new visit: it empties the
 * record, closes the dialogs and drops whatever the previous one was waiting for. The tabs need
 * nothing of their own: they are created again for each patient, and what arrives late reaches one
 * that is no longer on the screen.
 *
 * Leaving it with unsaved changes asks first (the guard of its route, #296), and only then is it
 * emptied. Changing tab loses nothing: one with unsaved work, or with a failure not seen yet, is
 * kept while it is hidden, and any other is drawn anew, so it never shows old data. Deactivating
 * does not leave the page but takes the clinical data off it, so it is refused, saying where, while
 * anything is unsaved.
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
    LeftAppointments,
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
    UnsavedSection,
  ],
  host: { '(window:beforeunload)': 'unsaved?.warnBeforeUnload($event)' },
  templateUrl: './patient-record.html',
  styleUrl: './patient-record.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientRecord {
  private readonly api = inject(Api);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);

  protected readonly unsaved = inject(UnsavedChanges, { optional: true });
  private readonly sections = viewChildren(UnsavedSection);

  protected readonly upcomingTabs = UPCOMING_TABS;

  protected readonly patient = signal<PatientDetails | null>(null);
  /** The patient as a list of one or none: the template draws the record again for each one. */
  protected readonly shown = computed(() => {
    const patient = this.patient();
    return patient ? [patient] : [];
  });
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
  /** The sections (translation keys) whose unsaved work refused the deactivation, if it did. */
  protected readonly unsavedIn = signal<readonly string[] | null>(null);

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

  /** The tabs that can be opened, in their order. */
  private readonly tabs = computed<readonly TabKey[]>(() => [
    'details',
    ...(this.isClinical() ? (['clinical'] as const) : []),
    'consents',
    'documents',
    ...(this.isAdmin() ? (['legalHolds'] as const) : []),
  ]);
  protected readonly tab = signal<TabKey>('details');
  protected readonly tabIndex = computed(() => Math.max(0, this.tabs().indexOf(this.tab())));
  /** The tabs drawn on opening them, each with a number that changes to draw it anew. */
  private readonly drawings = signal<Partial<Record<LazyTab, number>>>({});
  private lastDrawing = 0;

  private id = '';
  /**
   * Counts the records opened. Not the id: a patient opened again must not get an answer of the
   * first time.
   */
  private visit = 0;
  /** Count the reads: only the latest one may change what is shown. */
  private patientReads = 0;
  private clinicalReads = 0;
  private deactivating = false;

  constructor() {
    inject(ActivatedRoute)
      .paramMap.pipe(takeUntilDestroyed())
      .subscribe((params) => {
        this.id = params.get('id') ?? '';
        this.forgetPatient();
        if (this.unsaved) {
          this.unsaved.page = { subject: 'record', link: `/pacientes/${this.id}` };
        }
        void this.loadPatient();
      });
    inject(DestroyRef).onDestroy(() => {
      // What was waiting for an answer must not open a dialog on another screen.
      this.visit++;
      this.unsaved?.abandon();
      // Nor may one already open, which names the patient.
      this.dialog.closeAll();
    });
  }

  /** Empties the record: nothing of the previous patient stays, nor may arrive later. */
  private forgetPatient(): void {
    this.visit++;
    this.unsaved?.abandon();
    this.tab.set('details');
    this.drawings.set({});
    this.patient.set(null);
    this.forgetClinical();
    this.editing.set(false);
    this.busy.set(false);
    this.deactivating = false;
    this.outcome.set(null);
    this.actionFailure.set(null);
    this.underWay.set([]);
    this.unsavedIn.set(null);
    // They name the patient, and confirming one would act on a record no longer on the screen.
    this.dialog.closeAll();
  }

  /** Takes the clinical data off the screen, and drops what is still to arrive. */
  private forgetClinical(): void {
    this.clinicalReads++;
    this.clinical.set(null);
    this.clinicalState.set('loading');
  }

  /** The patient, and then the clinical data if they are active. */
  protected async loadPatient(): Promise<void> {
    const read = ++this.patientReads;
    this.patientState.set('loading');
    try {
      const patient = await this.api.invoke(getPatient, { id: this.id });
      if (read === this.patientReads) {
        this.patient.set(patient);
        this.patientState.set('ready');
        void this.loadClinical();
      }
    } catch (error) {
      if (read === this.patientReads) {
        this.patient.set(null);
        this.patientState.set(failedState(error));
      }
    }
  }

  /** The medical history and the allergies: only for the clinical roles, and of an active patient. */
  protected async loadClinical(): Promise<void> {
    const read = ++this.clinicalReads;
    if (!this.isClinical() || this.deactivated()) {
      return;
    }
    this.clinicalState.set('loading');
    try {
      const clinical = await this.api.invoke(getPatientClinicalData, { patientId: this.id });
      if (read === this.clinicalReads) {
        this.clinical.set(clinical);
        this.clinicalState.set('ready');
      }
    } catch (error) {
      if (read === this.clinicalReads) {
        this.clinical.set(null);
        this.clinicalState.set(failedState(error));
      }
    }
  }

  /**
   * Loads the clinical data again after a change, without going through «loading»: the tab keeps
   * its content, and what the user is typing in another section of it.
   */
  protected async refreshClinical(): Promise<void> {
    const read = ++this.clinicalReads;
    try {
      const clinical = await this.api.invoke(getPatientClinicalData, { patientId: this.id });
      if (read === this.clinicalReads) {
        this.clinical.set(clinical);
        this.clinicalState.set('ready');
        this.clinicalRevision.update((revision) => revision + 1);
      }
    } catch (error) {
      if (read === this.clinicalReads) {
        this.clinicalState.set(failedState(error));
      }
    }
  }

  protected openTab(index: number): void {
    this.showTab(this.tabs()[index]);
  }

  /** Leaves the current tab, kept only if it has something to lose, and opens another. */
  protected showTab(tab: TabKey | undefined): void {
    const left = this.tab();
    if (tab === undefined || tab === left) {
      return;
    }
    this.sectionOf(left)?.seen();
    this.drawings.update((drawings) => {
      const next = { ...drawings };
      if (isLazy(left) && !this.isKept(left)) {
        delete next[left];
      }
      if (isLazy(tab) && !(tab in next && this.isKept(tab))) {
        next[tab] = ++this.lastDrawing;
      }
      return next;
    });
    this.tab.set(tab);
  }

  /** The tab as a list of one or none, for the template to draw it anew when its number changes. */
  protected drawingOf(tab: LazyTab): readonly number[] {
    const drawing = this.drawings()[tab];
    return drawing === undefined ? [] : [drawing];
  }

  private isKept(tab: LazyTab): boolean {
    const section = this.sectionOf(tab);
    return !!section && (section.unseenFailure() || !!this.unsaved?.pending(section));
  }

  private sectionOf(tab: TabKey): UnsavedSection | undefined {
    return this.sections().find(
      (section) => section.appUnsavedSection() === `patients.tabs.${tab}`,
    );
  }

  protected edit(): void {
    this.outcome.set(null);
    this.editing.set(true);
  }

  protected saved(patient: PatientDetails): void {
    // The form of the previous patient lives until the screen is drawn again.
    if (patient.id !== this.id) {
      return;
    }
    this.patient.set(patient);
    this.editing.set(false);
    this.outcome.set('patients.record.saved');
  }

  /**
   * Warns of the patient's appointments and deactivates them, which cancels the ones to come. If
   * they changed since the warning, the server cancels nothing and this warns again. One under way
   * refuses it: the strip of alerts says when it is. So does anything unsaved, before asking and
   * again before sending it.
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
    if (this.refusedByUnsaved()) {
      this.deactivating = false;
      return;
    }
    const visit = this.visit;
    try {
      await this.confirmDeactivation(this.id, visit);
    } catch (error) {
      if (visit === this.visit) {
        this.actionFailure.set(toActionFailure(error));
      }
    } finally {
      if (visit === this.visit) {
        this.busy.set(false);
        this.deactivating = false;
      }
    }
  }

  /**
   * Whether something is unsaved or being saved, and says where. Not `mayLeave()`: nobody is
   * leaving, and it would take the user for gone.
   */
  private refusedByUnsaved(): boolean {
    const { unsaved } = this;
    if (!unsaved?.pending()) {
      this.unsavedIn.set(null);
      return false;
    }
    this.unsavedIn.set(
      this.sections()
        .filter((section) => unsaved.pending(section))
        .map((section) => section.appUnsavedSection()),
    );
    return true;
  }

  private async confirmDeactivation(id: string, visit: number): Promise<void> {
    let reason: DeactivationReason | null = null;
    let changed = false;
    for (;;) {
      const pending = await this.api.invoke(getPatientPendingAppointments, { id });
      // Not over the question of whether to leave, nor if the answer is yes.
      if ((await this.unsaved?.stays()) === false || visit !== this.visit) {
        return;
      }
      if (pending.underWay?.length) {
        this.underWay.set(momentsOf(pending.underWay, pending.timeZone));
        return;
      }
      if (this.refusedByUnsaved()) {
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
      if (reason === null || visit !== this.visit || this.refusedByUnsaved()) {
        return;
      }
      this.busy.set(true);
      try {
        await this.follow(
          this.api.invoke(deactivatePatient, {
            id,
            body: { reason, appointments: warnedOf(pending) },
          }),
        );
        break;
      } catch (error) {
        if (visit !== this.visit) {
          return;
        }
        const type = problemType(error);
        if (type !== APPOINTMENTS_CHANGED && type !== APPOINTMENT_UNDER_WAY) {
          throw error;
        }
        changed = true;
        this.busy.set(false);
      }
    }
    if (visit !== this.visit) {
      return;
    }
    // At once, without waiting for another answer: the clinical data are no longer available.
    this.patient.update((patient) => ({ ...patient, deactivatedAt: new Date().toISOString() }));
    this.forgetClinical();
    this.editing.set(false);
    this.outcome.set('patients.record.deactivated');
    // Only an administrator still sees a deactivated patient (with the reason); for anyone else
    // the record stays on screen, marked as deactivated.
    if (this.isAdmin()) {
      const deactivated = await this.api.invoke(getPatient, { id });
      if (visit === this.visit) {
        this.patient.set(deactivated);
      }
    }
  }

  /** Those the deactivated patient still had. Its button is gone: the focus goes to the outcome. */
  protected appointmentsCancelled(): void {
    this.actionFailure.set(null);
    this.outcome.set('patients.record.appointmentsCancelled');
    this.host.nativeElement.querySelector<HTMLElement>('.record__outcome')?.focus();
  }

  protected async reactivate(): Promise<void> {
    const { id, visit } = this;
    const reason = await askReason(this.dialog, {
      titleKey: 'patients.reactivation.title',
      messageKey: 'patients.reactivation.message',
      reasons: REACTIVATION_REASONS,
      reasonKeyPrefix: 'patients.reactivation.reasons.',
      confirmKey: 'patients.reactivation.confirm',
    });
    if (reason === null || visit !== this.visit) {
      return;
    }
    await this.act(async () => {
      const reactivated = await this.follow(
        this.api.invoke(reactivatePatient, { id, body: { reason } }),
      );
      if (visit !== this.visit) {
        return;
      }
      this.patient.set(reactivated);
      this.outcome.set('patients.record.reactivated');
      void this.loadClinical();
    });
  }

  private follow<T>(write: Promise<T>): Promise<T> {
    return this.unsaved?.save(write) ?? write;
  }

  private async act(action: () => Promise<void>): Promise<void> {
    const visit = this.visit;
    this.busy.set(true);
    this.outcome.set(null);
    this.actionFailure.set(null);
    try {
      await action();
    } catch (error) {
      if (visit === this.visit) {
        this.actionFailure.set(toActionFailure(error));
      }
    } finally {
      if (visit === this.visit) {
        this.busy.set(false);
      }
    }
  }
}
