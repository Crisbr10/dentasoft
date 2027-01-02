import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  output,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialog } from '@angular/material/dialog';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { destroyPatients } from '../../api/fn/patient-erasures-controller/destroy-patients';
import { exportBlockedPatient } from '../../api/fn/patient-erasures-controller/export-blocked-patient';
import { listBlockedPatients } from '../../api/fn/patient-erasures-controller/list-blocked-patients';
import { BlockedPatient } from '../../api/models/blocked-patient';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { askReason } from '../../shared/dialogs/reason-dialog';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { download } from '../../shared/files/download';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormSection } from '../../shared/layout/form-section';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { manageLegalHolds } from '../patients/legal-holds-dialog';
import { LEGAL_HOLD_REASONS, LEGAL_HOLD_REASON_KEY } from '../patients/legal-holds-reasons';

/** Why a blocked patient is, or is not, ready to be destroyed. */
type BlockedStatus = 'destroyable' | 'held' | 'noPeriod' | 'waiting';

/** What keeps a patient from being destroyed: a legal hold does, even once the period has ended. */
type Obstacle = 'heldEnded' | 'heldWaiting' | 'heldOnly' | 'noPeriod' | 'waiting';

/**
 * The blocked patients that are not destroyed yet (M04-T08, S9, S10, S12): the second step of an
 * erasure. A blocked patient is hidden from the whole clinic, so the list names them only by their
 * identifier, with the dates of their record. An administrator picks those whose blocking period
 * has ended (and who hold no active legal hold) and destroys them, after a confirmation that says
 * it is final: their data and documents are deleted and only a record without personal data stays.
 * The server destroys all or none, so a 409 is shown as it explains it and the list is read again.
 *
 * With nobody ticked, destroying only says so: it ticks nobody, asks nothing and leaves the focus on
 * the button. When nobody can be destroyed, it is disabled with the reason beside it (M00-T30).
 *
 * Two more actions are per patient: the legal export, for a claim, a proceeding or a request of
 * an authority (the reason is mandatory and goes to the audit log), and their legal holds, which a
 * blocked patient can still receive and which stop the destruction.
 */
@Component({
  selector: 'app-blocked-patients',
  imports: [
    Alert,
    DatePipe,
    FailureMessage,
    FormSection,
    MatButtonModule,
    MatCheckboxModule,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './blocked-patients.html',
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BlockedPatients implements OnInit {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly transloco = inject(TranslocoService);
  private readonly clinic = inject(ActiveClinic);

  /** The user wants to set the blocking period, which is another block of the page. */
  readonly periodWanted = output<void>();

  protected readonly state = signal<LoadState>('loading');
  protected readonly patients = signal<readonly BlockedPatient[]>([]);
  /** The ids of the patients ticked, always among those that can be destroyed. */
  protected readonly selected = signal<ReadonlySet<string>>(new Set());
  protected readonly working = signal(false);
  /** The id of the patient being exported. */
  protected readonly exporting = signal<string | null>(null);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** Destroying was pressed with nobody ticked; until somebody is. */
  private readonly nobodyChosen = signal(false);
  protected readonly shownFailure = computed<SaveFailure | null>(() =>
    this.nobodyChosen()
      ? {
          kind: 'problem',
          title: null,
          detail: this.transloco.translate('privacy.blocked.chooseOne'),
        }
      : this.failure(),
  );
  protected readonly destroyed = signal<number | null>(null);
  protected readonly exported = signal(false);

  protected readonly destroyable = computed(() =>
    this.patients().filter((patient) => this.canDestroy(patient)),
  );
  protected readonly allSelected = computed(
    () => this.destroyable().length > 0 && this.selected().size === this.destroyable().length,
  );
  protected readonly someSelected = computed(() => this.selected().size > 0 && !this.allSelected());
  /** The clinic has not set the blocking period: nothing can be destroyed until it does. */
  protected readonly periodMissing = computed(() =>
    this.patients().some((patient) => !patient.destroyableFrom),
  );

  /** When the first of those only waiting for their period can be destroyed. */
  protected readonly firstDestroyable = computed<string | null>(() => {
    const dates = this.patients().flatMap((patient) =>
      !patient.held && patient.destroyableFrom ? patient.destroyableFrom : [],
    );
    return dates.sort((a, b) => Date.parse(a) - Date.parse(b))[0] ?? null;
  });
  /** Why nobody in the list can be destroyed; null when somebody can. */
  protected readonly nobody = computed<'noPeriod' | 'waiting' | 'held' | null>(() => {
    if (this.destroyable().length > 0) {
      return null;
    }
    if (this.periodMissing()) {
      return 'noPeriod';
    }
    return this.firstDestroyable() ? 'waiting' : 'held';
  });
  /** As the backend: only an administrator changes the clinic's settings. */
  protected readonly canSetPeriod = computed(() => this.clinic.roles().includes('ADMIN_CLINICA'));

  ngOnInit(): void {
    void this.load();
  }

  /** Reads the list again, from outside: patients were blocked. */
  async reload(): Promise<void> {
    await this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    this.failure.set(null);
    try {
      this.show(await this.api.invoke(listBlockedPatients, {}));
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  protected id(patient: BlockedPatient): string {
    return patient.erasure?.patientId ?? '';
  }

  /** The first characters of the identifier: enough to tell the patients apart on screen. */
  protected shortId(patient: BlockedPatient): string {
    return this.id(patient).slice(0, 8);
  }

  protected status(patient: BlockedPatient): BlockedStatus {
    if (patient.held) {
      return 'held';
    }
    if (patient.destroyable) {
      return 'destroyable';
    }
    return patient.destroyableFrom ? 'waiting' : 'noPeriod';
  }

  protected canDestroy(patient: BlockedPatient): boolean {
    return patient.destroyable === true && patient.held !== true && this.id(patient) !== '';
  }

  /** What its row says under the status, for a patient who cannot be destroyed. */
  protected why(patient: BlockedPatient): Obstacle {
    if (!patient.held) {
      return patient.destroyableFrom ? 'waiting' : 'noPeriod';
    }
    if (!patient.destroyableFrom) {
      return 'heldOnly';
    }
    return Date.parse(patient.destroyableFrom) > Date.now() ? 'heldWaiting' : 'heldEnded';
  }

  protected isSelected(patient: BlockedPatient): boolean {
    return this.selected().has(this.id(patient));
  }

  protected toggle(patient: BlockedPatient, checked: boolean): void {
    const id = this.id(patient);
    this.nobodyChosen.set(false);
    this.selected.update((current) => {
      const next = new Set(current);
      if (checked) {
        next.add(id);
      } else {
        next.delete(id);
      }
      return next;
    });
  }

  protected toggleAll(checked: boolean): void {
    this.nobodyChosen.set(false);
    this.selected.set(
      checked ? new Set(this.destroyable().map((patient) => this.id(patient))) : new Set(),
    );
  }

  protected async destroy(): Promise<void> {
    if (this.nobody() !== null || this.working()) {
      return;
    }
    const ids = [...this.selected()];
    if (ids.length === 0) {
      this.failure.set(null);
      this.destroyed.set(null);
      this.exported.set(false);
      this.nobodyChosen.set(true);
      return;
    }
    const confirmed = await confirm(this.dialog, {
      titleKey: 'privacy.blocked.confirm.title',
      messageKey:
        ids.length === 1
          ? 'privacy.blocked.confirm.messageOne'
          : 'privacy.blocked.confirm.messageMany',
      messageParams: { count: ids.length },
      confirmKey: 'privacy.blocked.confirm.action',
    });
    if (!confirmed) {
      return;
    }
    this.working.set(true);
    this.failure.set(null);
    this.destroyed.set(null);
    this.exported.set(false);
    try {
      const records = await this.api.invoke(destroyPatients, { body: { patientIds: ids } });
      this.destroyed.set(records.length);
      await this.refresh();
    } catch (error) {
      this.failure.set(toActionFailure(error));
      await this.refreshIfStale(error);
    } finally {
      this.working.set(false);
    }
  }

  /** The legal export of a blocked patient: why it is needed is mandatory, and audited. */
  protected async legalExport(patient: BlockedPatient): Promise<void> {
    const reason = await askReason(this.dialog, {
      titleKey: 'privacy.legalExport.title',
      messageKey: 'privacy.legalExport.message',
      reasons: LEGAL_HOLD_REASONS,
      reasonKeyPrefix: LEGAL_HOLD_REASON_KEY,
      labelKey: 'privacy.legalExport.reasonLabel',
      confirmKey: 'privacy.legalExport.action',
    });
    if (reason === null) {
      return;
    }
    const id = this.id(patient);
    this.nobodyChosen.set(false);
    this.exporting.set(id);
    this.failure.set(null);
    this.destroyed.set(null);
    this.exported.set(false);
    try {
      const document = await this.api.invoke(exportBlockedPatient, {
        patientId: id,
        body: { reason },
      });
      // Named by the record number, as the backend names it; never by the patient's name.
      download(
        new Blob([JSON.stringify(document, null, 2)], { type: 'application/json' }),
        this.transloco.translate('privacy.export.fileName', {
          record: recordNumberOf(document) ?? this.shortId(patient),
        }),
      );
      this.exported.set(true);
    } catch (error) {
      this.failure.set(toActionFailure(error));
      await this.refreshIfStale(error);
    } finally {
      this.exporting.set(null);
    }
  }

  /** Their legal holds, in a dialog: a hold keeps the patient from being destroyed. */
  protected async holds(patient: BlockedPatient): Promise<void> {
    await manageLegalHolds(this.dialog, this.id(patient));
    // A hold may have been placed or lifted: read the list again, without going through «loading».
    await this.refresh();
  }

  private async refreshIfStale(error: unknown): Promise<void> {
    // Not destroyable any more (409) or no longer blocked (404): the list on screen is out of date.
    if (error instanceof HttpErrorResponse && (error.status === 404 || error.status === 409)) {
      await this.refresh();
    }
  }

  private async refresh(): Promise<void> {
    try {
      this.show(await this.api.invoke(listBlockedPatients, {}));
    } catch {
      // What is shown stays; the outcome of the action is already said.
    }
  }

  private show(patients: BlockedPatient[]): void {
    this.nobodyChosen.set(false);
    this.patients.set(patients);
    // Only what can still be destroyed stays ticked.
    const destroyable = new Set(
      patients.filter((patient) => this.canDestroy(patient)).map((patient) => this.id(patient)),
    );
    this.selected.update((current) => new Set([...current].filter((id) => destroyable.has(id))));
    this.state.set(patients.length > 0 ? 'ready' : 'empty');
  }
}

/** The record number in the patient section of an export, which the generated type leaves out. */
function recordNumberOf(document: object): number | null {
  const patient = (document as { patient?: { recordNumber?: unknown } }).patient;
  return typeof patient?.recordNumber === 'number' ? patient.recordNumber : null;
}
