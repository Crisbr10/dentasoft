import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatPaginatorModule, PageEvent } from '@angular/material/paginator';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatRadioModule } from '@angular/material/radio';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { searchPatients } from '../../api/fn/patients-controller/search-patients';
import { PagedModelPatientSummary } from '../../api/models/paged-model-patient-summary';
import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { ActiveClinic, hasAnyRole } from '../../core/clinic/active-clinic';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { providePaginatorIntl } from '../../shared/lists/paginator-intl';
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
 * «Pacientes» (M04-T06): the active clinic's patients, searched by name, document, telephone or
 * record number. The terms travel only in the body of POST /patients/search, never in the URL,
 * and the last search is kept in memory (PatientSearchState). Only ADMIN_CLINICA chooses to see
 * deactivated patients; for anyone else the backend answers 403.
 */
@Component({
  selector: 'app-patients-list',
  imports: [
    ControlError,
    DatePipe,
    FailureMessage,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatPaginatorModule,
    MatProgressSpinnerModule,
    MatRadioModule,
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
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected readonly pageSize = PATIENTS_PAGE_SIZE;
  protected readonly statuses = STATUSES;
  protected readonly canCreate = computed(() => hasAnyRole(this.clinic.roles(), PATIENT_EDITORS));
  protected readonly canFilterStatus = computed(() =>
    hasAnyRole(this.clinic.roles(), PATIENT_ADMINS),
  );

  protected readonly form = new FormGroup({
    name: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(100)] }),
    nationalId: new FormControl('', { nonNullable: true }),
    phone: new FormControl('', { nonNullable: true }),
    recordNumber: new FormControl('', {
      nonNullable: true,
      validators: [Validators.pattern(/^\s*[1-9]\d*\s*$/)],
    }),
    status: new FormControl<PatientStatusFilter>('ACTIVE', { nonNullable: true }),
  });

  protected readonly page = signal<PagedModelPatientSummary | null>(null);
  protected readonly loading = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The search the list shows, so the paginator pages that one and not what is being typed. */
  private shown: PatientSearchCriteria = EMPTY_CRITERIA;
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
      focusFirstInvalid(this.form, this.host.nativeElement);
      return Promise.resolve();
    }
    return this.load(this.form.getRawValue(), 0);
  }

  protected clearSearch(): Promise<void> {
    this.form.reset(EMPTY_CRITERIA);
    return this.load(EMPTY_CRITERIA, 0);
  }

  protected changePage(event: PageEvent): Promise<void> {
    return this.load(this.shown, event.pageIndex);
  }

  protected retry(): Promise<void> {
    return this.load(this.shown, this.shownPage);
  }

  private async load(criteria: PatientSearchCriteria, pageIndex: number): Promise<void> {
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
      const lastPage = (page.page?.totalPages ?? 0) - 1;
      if (page.content?.length === 0 && pageIndex > lastPage && lastPage >= 0) {
        // A remembered page can be past the end once patients leave the search: show the last one.
        return await this.load(criteria, lastPage);
      }
      this.page.set(page);
    } catch (error) {
      this.page.set(null);
      this.failure.set(toSaveFailure(this.form, error));
    } finally {
      this.loading.set(false);
    }
  }

  /** Only the criteria given: an empty one would filter by an empty value. */
  private request(criteria: PatientSearchCriteria): PatientSearchRequest {
    const request: PatientSearchRequest = {};
    const name = criteria.name.trim();
    const nationalId = criteria.nationalId.trim();
    const phone = criteria.phone.trim();
    const recordNumber = criteria.recordNumber.trim();
    if (name) {
      request.name = name;
    }
    if (nationalId) {
      request.nationalId = nationalId;
    }
    if (phone) {
      request.phone = phone;
    }
    if (recordNumber) {
      request.recordNumber = Number(recordNumber);
    }
    if (this.canFilterStatus()) {
      request.status = criteria.status;
    }
    return request;
  }
}
