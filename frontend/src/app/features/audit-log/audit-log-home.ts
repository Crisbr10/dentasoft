import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { export$ } from '../../api/fn/audit-log-controller/export';
import { list4 } from '../../api/fn/audit-log-controller/list-4';
import { list3 } from '../../api/fn/clinic-users-controller/list-3';
import { AuditLogEntry } from '../../api/models/audit-log-entry';
import { ClinicUserDetails } from '../../api/models/clinic-user-details';
import { PagedModelAuditLogEntry } from '../../api/models/paged-model-audit-log-entry';
import { download } from '../../shared/files/download';
import { ControlError } from '../../shared/forms/control-error';
import { provideDates } from '../../shared/forms/dates';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { EmptyState } from '../../shared/layout/empty-state';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { providePaginatorIntl } from '../../shared/lists/paginator-intl';

/** Entries per page of the log. */
export const AUDIT_LOG_PAGE_SIZE = 50;

/** Users per page while the user filter reads them (the backend accepts up to 100). */
const USERS_PAGE_SIZE = 100;

/** The name the downloaded file gets. */
export const EXPORT_FILE_NAME = 'registro-de-auditoria.csv';

type Action = NonNullable<AuditLogEntry['action']>;
type EntityType = NonNullable<AuditLogEntry['entityType']>;

const ACTIONS: readonly Action[] = ['CREATE', 'READ', 'UPDATE', 'DELETE'];
/**
 * Every kind of record, in the order the filter offers them. As a record of the API's type, so
 * that a new one does not compile until it is here (#335).
 */
const ENTITY_TYPES = Object.keys({
  CLINIC: true,
  CLINIC_SETTINGS: true,
  LOCATION: true,
  HOURS_OF_OPERATION: true,
  CLINIC_MEMBERSHIP: true,
  PRACTITIONER_ROLE: true,
  PATIENT: true,
  PATIENT_CONTACT: true,
  PATIENT_STATUS_CHANGE: true,
  MEDICAL_HISTORY: true,
  ALLERGY: true,
  PATIENT_CLINICAL: true,
  PATIENT_CLINICAL_HISTORY: true,
  ALLERGY_ALERT: true,
  CONSENT_TEXT: true,
  CONSENT_RECORD: true,
  CONSENT_PURPOSE: true,
  PATIENT_CONSENTS: true,
  PATIENT_RETENTION: true,
  PATIENT_EXPORT: true,
  BLOCKED_PATIENT_EXPORT: true,
  PATIENT_LEGAL_HOLD: true,
  PATIENT_ERASURE: true,
  PATIENT_ERASURE_CANDIDATES: true,
  DOCUMENT: true,
  PATIENT_DOCUMENTS: true,
  DOCUMENT_QUARANTINE: true,
  DOCUMENT_DOWNLOAD_URL: true,
  CLINIC_LOGO: true,
  APPOINTMENT: true,
  PRACTITIONER_SCHEDULE: true,
  AVAILABILITY_BLOCK: true,
  AUDIT_LOG: true,
  AUDIT_LOG_EXPORT: true,
} satisfies Record<EntityType, true>) as EntityType[];

/** The filters as the API takes them: instants, and always an end. */
interface Query {
  readonly actorId: string | null;
  readonly action: Action | null;
  readonly entityType: EntityType | null;
  readonly from: string | null;
  readonly to: string;
}

/** A user the filter offers. */
interface UserOption {
  readonly id: string;
  readonly label: string;
}

/**
 * «Seguridad y auditoría» of the configuration area (M01-T09): the active clinic's audit log,
 * newest first, filtered by user, action, kind of record and dates, and exported to CSV. Only
 * ADMIN_CLINICA sees the section, and the backend allows the log to no one else; every
 * consultation and export is recorded there too.
 *
 * - Each consultation adds an entry newer than all the others, so the list is always read up to
 *   a fixed end (`to`): the moment the filters were applied, or the day the user chose if it is
 *   earlier. Paging then neither repeats nor skips entries.
 * - The dates are calendar days in this computer's time zone, which the list names: a day runs
 *   from its midnight to the next one. Times are shown in that zone too.
 * - Names come from the backend; a user it cannot name shows «Nombre no disponible» and their id.
 */
@Component({
  selector: 'app-audit-log-home',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    EmptyState,
    FailureMessage,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatPaginatorModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  providers: [providePaginatorIntl(), provideDates()],
  templateUrl: './audit-log-home.html',
  styleUrl: './audit-log-home.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AuditLogHome implements OnInit {
  private readonly api = inject(Api);

  protected readonly pageSize = AUDIT_LOG_PAGE_SIZE;
  protected readonly actions = ACTIONS;
  protected readonly entityTypes = ENTITY_TYPES;
  protected readonly timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone;

  protected readonly filters = new FormGroup({
    actorId: new FormControl<string | null>(null),
    action: new FormControl<Action | null>(null),
    entityType: new FormControl<EntityType | null>(null),
    from: new FormControl<Date | null>(null),
    to: new FormControl<Date | null>(null),
  });

  protected readonly users = signal<readonly UserOption[]>([]);
  protected readonly usersFailed = signal(false);
  protected readonly periodInvalid = signal(false);

  protected readonly page = signal<PagedModelAuditLogEntry | null>(null);
  protected readonly loading = signal(true);
  protected readonly loadFailed = signal(false);
  protected readonly exporting = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly exported = signal(false);

  /** The filters the list shows, with their fixed end; paging and exporting use them. */
  private query: Query = AuditLogHome.queryOf(null, null, null, null, null, new Date());

  private readonly dateTime = new Intl.DateTimeFormat('es', {
    dateStyle: 'short',
    timeStyle: 'medium',
  });

  ngOnInit(): void {
    void this.load(0);
    void this.loadUsers();
  }

  /** Applies the filters, from the first page, up to now. */
  protected apply(): Promise<void> {
    const { actorId, action, entityType, from, to } = this.filters.getRawValue();
    if (this.filters.invalid) {
      // A day that cannot be read (31/02/2026): its field says so, and nothing is asked.
      this.filters.markAllAsTouched();
      return Promise.resolve();
    }
    if (from && to && to < from) {
      this.periodInvalid.set(true);
      return Promise.resolve();
    }
    this.periodInvalid.set(false);
    this.query = AuditLogHome.queryOf(actorId, action, entityType, from, to, new Date());
    this.clearOutcome();
    return this.load(0);
  }

  protected clear(): Promise<void> {
    this.filters.reset();
    return this.apply();
  }

  protected changePage(event: PageEvent): Promise<void> {
    this.clearOutcome();
    return this.load(event.pageIndex);
  }

  protected retry(): Promise<void> {
    return this.load(this.page()?.page?.number ?? 0);
  }

  protected async export(): Promise<void> {
    this.exporting.set(true);
    this.clearOutcome();
    try {
      const file = await this.api.invoke(export$, this.params());
      download(file, EXPORT_FILE_NAME);
      this.exported.set(true);
    } catch (error) {
      this.failure.set(toActionFailure(await withTextBody(error)));
    } finally {
      this.exporting.set(false);
    }
  }

  protected time(entry: AuditLogEntry): string {
    return entry.occurredAt ? this.dateTime.format(new Date(entry.occurredAt)) : '';
  }

  protected async load(pageIndex: number): Promise<void> {
    this.loading.set(true);
    this.loadFailed.set(false);
    try {
      this.page.set(
        await this.api.invoke(list4, {
          ...this.params(),
          pageable: { page: pageIndex, size: AUDIT_LOG_PAGE_SIZE },
        }),
      );
    } catch {
      this.loadFailed.set(true);
    } finally {
      this.loading.set(false);
    }
  }

  private params() {
    const { actorId, action, entityType, from, to } = this.query;
    return {
      ...(actorId ? { actorId } : {}),
      ...(action ? { action } : {}),
      ...(entityType ? { entityType } : {}),
      ...(from ? { from } : {}),
      to,
    };
  }

  private clearOutcome(): void {
    this.failure.set(null);
    this.exported.set(false);
  }

  /** Every page of the clinic's users, for the filter; the log can be filtered without them. */
  private async loadUsers(): Promise<void> {
    try {
      const users: ClinicUserDetails[] = [];
      for (let page = 0; ; page++) {
        const result = await this.api.invoke(list3, { pageable: { page, size: USERS_PAGE_SIZE } });
        users.push(...result.content);
        if (page + 1 >= result.page.totalPages) {
          break;
        }
      }
      this.users.set(users.flatMap(option));
    } catch {
      this.usersFailed.set(true);
    }
  }

  /**
   * The filters as instants. A day is local: it starts at midnight in this computer's time zone,
   * and the last day chosen ends at the next midnight. The end is never later than `now`.
   */
  static queryOf(
    actorId: string | null,
    action: Action | null,
    entityType: EntityType | null,
    from: Date | null,
    to: Date | null,
    now: Date,
  ): Query {
    const end = to ? startOfDay(to, 1) : now;
    return {
      actorId,
      action,
      entityType,
      from: from ? startOfDay(from, 0).toISOString() : null,
      to: (end < now ? end : now).toISOString(),
    };
  }
}

/** Midnight, local time, of the day `days` after the calendar day of `date`. */
function startOfDay(date: Date, days: number): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate() + days);
}

/** A user who accepted the invitation, by name (or email); invitations still pending are left out. */
function option(user: ClinicUserDetails): UserOption[] {
  if (user.invitationPending || !user.userId) {
    return [];
  }
  const name = [user.profile?.firstName, user.profile?.lastName].filter(Boolean).join(' ');
  const label = name || user.profile?.email || user.userId;
  return [{ id: user.userId, label }];
}

/**
 * The export answers in binary, so its errors arrive as a Blob too: their ProblemDetail is read
 * as text for `toActionFailure`.
 */
async function withTextBody(error: unknown): Promise<unknown> {
  if (error instanceof HttpErrorResponse && error.error instanceof Blob) {
    return new HttpErrorResponse({
      error: await error.error.text(),
      status: error.status,
      statusText: error.statusText,
      headers: error.headers,
      url: error.url ?? undefined,
    });
  }
  return error;
}
