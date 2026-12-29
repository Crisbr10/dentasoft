import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnInit,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { searchPatients } from '../../api/fn/patients-controller/search-patients';
import { PagedModelPatientSummary } from '../../api/models/paged-model-patient-summary';
import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { ActiveClinic, hasAnyRole } from '../../core/clinic/active-clinic';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { ListToolbar } from '../../shared/layout/list-toolbar';
import { providePaginatorIntl } from '../../shared/lists/paginator-intl';
import { DeactivatedWithAppointments } from './deactivated-with-appointments';
import {
  PATIENT_QUERY_CRITERIA,
  PATIENT_QUERY_MAX_LENGTH,
  classifyPatientQuery,
} from './patient-query';
import { PATIENT_ADMINS, PATIENT_EDITORS } from './patient-roles';
import {
  EMPTY_CRITERIA,
  PatientSearchCriteria,
  PatientSearchState,
  PatientStatusFilter,
} from './patient-search-state';

/** Patients per page of the list (the backend accepts up to 100). */
export const PATIENTS_PAGE_SIZE = 20;

const STATUSES: readonly PatientStatusFilter[] = ['ACTIVE', 'DEACTIVATED', 'ALL'];

/**
 * «Pacientes» (M04-T06), a list page of DESIGN.md «Maquetación» (M00-T17): the active clinic's
 * patients, searched from one field. What is typed is read as a document, a telephone, a record
 * number or a name (classifyPatientQuery) and sent as that criterion of POST /patients/search,
 * never in the URL; the last search, its status and its page are kept in memory
 * (PatientSearchState). Only ADMIN_CLINICA chooses to see deactivated patients; for anyone else
 * the backend answers 403.
 */
@Component({
  selector: 'app-patients-list',
  imports: [
    ControlError,
    DatePipe,
    DeactivatedWithAppointments,
    FailureMessage,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatPaginatorModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    ListToolbar,
    Page,
    PageHeader,
    ReactiveFormsModule,
    RouterLink,
    TranslocoPipe,
  ],
  providers: [providePaginatorIntl()],
  templateUrl: './patients-list.html',
  styleUrl: './patients-list.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientsList implements OnInit {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly state = inject(PatientSearchState);

  protected readonly pageSize = PATIENTS_PAGE_SIZE;
  protected readonly queryMaxLength = PATIENT_QUERY_MAX_LENGTH;
  protected readonly statuses = STATUSES;
  protected readonly canCreate = computed(() => hasAnyRole(this.clinic.roles(), PATIENT_EDITORS));
  protected readonly canFilterStatus = computed(() =>
    hasAnyRole(this.clinic.roles(), PATIENT_ADMINS),
  );

  protected readonly form = new FormGroup({
    query: new FormControl('', {
      nonNullable: true,
      validators: [Validators.maxLength(PATIENT_QUERY_MAX_LENGTH)],
    }),
    status: new FormControl<PatientStatusFilter>('ACTIVE', { nonNullable: true }),
  });

  private readonly queryField = viewChild.required<ElementRef<HTMLInputElement>>('queryField');

  protected readonly page = signal<PagedModelPatientSummary | null>(null);
  protected readonly loading = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The number of patients found, for the header; none while searching or after a failure. */
  protected readonly count = computed(() =>
    this.loading() ? null : (this.page()?.page?.totalElements ?? null),
  );
  /** The search the list shows, so the paginator pages that one and not what is being typed. */
  private shown: PatientSearchCriteria = EMPTY_CRITERIA;
  /** How many searches were asked for: the number of the last one. */
  private lastLoad = 0;
  /** The page asked for last, so a retry asks for the same one even after a failure. */
  private shownPage = 0;

  ngOnInit(): void {
    const saved = this.state.restore();
    const criteria = saved?.criteria ?? EMPTY_CRITERIA;
    this.form.setValue(
      this.canFilterStatus() ? criteria : { ...criteria, status: EMPTY_CRITERIA.status },
    );
    void this.load(this.form.getRawValue(), saved?.pageIndex ?? 0);
  }

  protected search(): Promise<void> {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      this.queryField().nativeElement.focus();
      return Promise.resolve();
    }
    return this.load(this.form.getRawValue(), 0);
  }

  protected clearSearch(): Promise<void> {
    this.form.reset();
    return this.load(EMPTY_CRITERIA, 0);
  }

  protected changePage(event: PageEvent): Promise<void> {
    return this.load(this.shown, event.pageIndex);
  }

  protected retry(): Promise<void> {
    return this.load(this.shown, this.shownPage);
  }

  private async load(criteria: PatientSearchCriteria, pageIndex: number): Promise<void> {
    // Only the last search asked for may change the list: an earlier one can answer after it.
    const ticket = ++this.lastLoad;
    this.loading.set(true);
    this.failure.set(null);
    this.shown = criteria;
    this.shownPage = pageIndex;
    this.state.save(criteria, pageIndex);
    try {
      const page = await this.api.invoke(searchPatients, {
        pageable: { page: pageIndex, size: PATIENTS_PAGE_SIZE },
        body: this.request(criteria),
      });
      if (ticket !== this.lastLoad) {
        return;
      }
      const lastPage = (page.page?.totalPages ?? 0) - 1;
      if (page.content?.length === 0 && pageIndex > lastPage && lastPage >= 0) {
        // A remembered page can be past the end once patients leave the search: show the last one.
        return await this.load(criteria, lastPage);
      }
      this.page.set(page);
    } catch (error) {
      if (ticket === this.lastLoad) {
        this.page.set(null);
        this.failure.set(this.failureOf(error));
      }
    } finally {
      if (ticket === this.lastLoad) {
        this.loading.set(false);
      }
    }
  }

  /** The criterion the text is read as, and the status for those who may choose it. */
  private request(criteria: PatientSearchCriteria): PatientSearchRequest {
    const request: PatientSearchRequest = classifyPatientQuery(criteria.query);
    if (this.canFilterStatus()) {
      request.status = criteria.status;
    }
    return request;
  }

  /**
   * A refused search. The backend names the criterion it refused (name, nationalId, phone or
   * recordNumber); all of them come from the only field, so its message goes there.
   */
  private failureOf(error: unknown): SaveFailure {
    const criteria = new FormGroup(
      Object.fromEntries(PATIENT_QUERY_CRITERIA.map((name) => [name, new FormControl('')])),
    );
    // `validation` only when every refused field is one of the criteria; anything else is shown as
    // the ProblemDetail.
    const failure = toSaveFailure(criteria, error);
    const refused = Object.values(criteria.controls).find((control) => control.hasError('server'));
    if (failure.kind === 'validation' && refused) {
      const query = this.form.controls.query;
      query.setErrors({ server: refused.getError('server') });
      query.markAsTouched();
    }
    return failure;
  }
}
