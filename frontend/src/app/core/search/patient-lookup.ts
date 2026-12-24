import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import {
  Observable,
  catchError,
  defer,
  distinctUntilChanged,
  map,
  of,
  startWith,
  switchMap,
  tap,
  timer,
} from 'rxjs';

import { Api } from '../../api/api';
import { searchPatients } from '../../api/fn/patients-controller/search-patients';
import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { PatientSummary } from '../../api/models/patient-summary';
import { ActiveClinic } from '../clinic/active-clinic';

/** A search by name starts from this many characters (DESIGN.md «Maquetación», «Marco»). */
export const MIN_SEARCH_CHARS = 3;
/** The search waits for this long without typing. */
export const SEARCH_DEBOUNCE_MS = 300;
/** Patients the list shows; whoever needs more uses the patients page. */
export const MAX_RESULTS = 8;
/** The backend accepts up to 100 characters in a name. */
export const MAX_LENGTH = 100;

export type LookupState =
  | { readonly kind: 'idle' }
  | { readonly kind: 'short' }
  | { readonly kind: 'loading' }
  | { readonly kind: 'error' }
  | {
      readonly kind: 'results';
      readonly patients: readonly PatientSummary[];
      readonly more: boolean;
    };

export const IDLE: LookupState = { kind: 'idle' };
const SHORT: LookupState = { kind: 'short' };
const LOADING: LookupState = { kind: 'loading' };
const ERROR: LookupState = { kind: 'error' };

/**
 * Finds patients while someone types, for the top bar and for the forms that ask for one. Every
 * search is audited by the backend (@AuditedListRead), so it asks as little as possible: 300 ms
 * after the last key, never for the text it already asked, and the previous request is cancelled
 * when the text changes. The text travels only in the body of the POST.
 */
@Injectable({ providedIn: 'root' })
export class PatientLookup {
  private readonly http = inject(HttpClient);
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);

  /** `criteriaOf` says what a text searches by, or null while it is too short to search. */
  results(
    texts: Observable<string>,
    criteriaOf: (text: string) => PatientSearchRequest | null,
  ): Observable<LookupState> {
    return defer(() => {
      let last = IDLE;
      return texts.pipe(
        // The same text is not asked for twice, unless the last attempt failed: the list then says
        // «Inténtalo de nuevo», and typing it again has to try again.
        distinctUntilChanged((previous, text) => previous === text && last !== ERROR),
        // A new text drops both the wait and the request of the previous one.
        switchMap((text): Observable<LookupState> => {
          if (text.length === 0) {
            return of(IDLE);
          }
          const criteria = criteriaOf(text);
          if (criteria === null) {
            return of(SHORT);
          }
          // Without an active clinic there is no list to search (a platform administrator).
          if (this.clinic.id() === null) {
            return of(IDLE);
          }
          return timer(SEARCH_DEBOUNCE_MS).pipe(
            switchMap(() => this.search(criteria)),
            startWith(LOADING),
          );
        }),
        tap((state) => (last = state)),
      );
    });
  }

  private search(criteria: PatientSearchRequest): Observable<LookupState> {
    return searchPatients(this.http, this.api.rootUrl, {
      pageable: { page: 0, size: MAX_RESULTS },
      body: criteria,
    }).pipe(
      map(({ body }): LookupState => {
        const patients = body.content ?? [];
        return {
          kind: 'results',
          patients,
          more: (body.page?.totalElements ?? 0) > patients.length,
        };
      }),
      // Whatever the failure, the text is not logged: the list only says it failed.
      catchError(() => of(ERROR)),
    );
  }
}
