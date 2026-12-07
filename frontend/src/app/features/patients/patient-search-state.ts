import { Injectable, inject } from '@angular/core';

import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { ActiveClinic } from '../../core/clinic/active-clinic';

export type PatientStatusFilter = NonNullable<PatientSearchRequest['status']>;

/** What the user typed in the search form, as typed. */
export interface PatientSearchCriteria {
  readonly name: string;
  readonly nationalId: string;
  readonly phone: string;
  readonly recordNumber: string;
  readonly status: PatientStatusFilter;
}

export const EMPTY_CRITERIA: PatientSearchCriteria = {
  name: '',
  nationalId: '',
  phone: '',
  recordNumber: '',
  status: 'ACTIVE',
};

interface SavedSearch {
  readonly clinicId: string;
  readonly criteria: PatientSearchCriteria;
  readonly pageIndex: number;
}

/**
 * The last patient search, so going back from a record shows the same list. It lives in memory
 * only: names, documents and telephones are personal data, so they never go to localStorage,
 * sessionStorage or the URL (M04-T06). A reload forgets it, and so does a logout or an expired
 * session, because both leave the app for Keycloak (Session). It belongs to the clinic it was made
 * in: another clinic starts with an empty search.
 */
@Injectable({ providedIn: 'root' })
export class PatientSearchState {
  private readonly clinic = inject(ActiveClinic);
  private saved: SavedSearch | null = null;

  /** The search made in the active clinic, if any. */
  restore(): { criteria: PatientSearchCriteria; pageIndex: number } | null {
    const saved = this.saved;
    if (saved === null || saved.clinicId !== this.clinic.id()) {
      return null;
    }
    return { criteria: saved.criteria, pageIndex: saved.pageIndex };
  }

  save(criteria: PatientSearchCriteria, pageIndex: number): void {
    const clinicId = this.clinic.id();
    this.saved = clinicId === null ? null : { clinicId, criteria, pageIndex };
  }

  clear(): void {
    this.saved = null;
  }
}
