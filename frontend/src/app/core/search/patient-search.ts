import { HttpClient } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import {
  MatAutocompleteModule,
  MatAutocompleteSelectedEvent,
} from '@angular/material/autocomplete';
import { MatIconModule } from '@angular/material/icon';
import { Router } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import {
  Observable,
  catchError,
  distinctUntilChanged,
  map,
  of,
  startWith,
  switchMap,
  timer,
} from 'rxjs';

import { Api } from '../../api/api';
import { searchPatients } from '../../api/fn/patients-controller/search-patients';
import { PatientSummary } from '../../api/models/patient-summary';
import { ActiveClinic } from '../clinic/active-clinic';

/** The search starts from this many characters (DESIGN.md «Maquetación», «Marco»). */
export const MIN_SEARCH_CHARS = 3;
/** The search waits for this long without typing. */
export const SEARCH_DEBOUNCE_MS = 300;
/** Patients the list shows; whoever needs more uses the patients page. */
export const MAX_RESULTS = 8;
/** The backend accepts up to 100 characters in a name. */
const MAX_LENGTH = 100;

type SearchState =
  | { readonly kind: 'idle' }
  | { readonly kind: 'short' }
  | { readonly kind: 'loading' }
  | { readonly kind: 'error' }
  | {
      readonly kind: 'results';
      readonly patients: readonly PatientSummary[];
      readonly more: boolean;
    };

const IDLE: SearchState = { kind: 'idle' };
const SHORT: SearchState = { kind: 'short' };
const LOADING: SearchState = { kind: 'loading' };
const ERROR: SearchState = { kind: 'error' };

let nextId = 0;

/** Whether the keyboard of this device has ⌘ rather than Ctrl (a Mac, an iPad). */
export function isApplePlatform(): boolean {
  const browser = navigator as Navigator & { userAgentData?: { platform?: string } };
  return /mac|iphone|ipad|ipod/i.test(browser.userAgentData?.platform ?? browser.platform ?? '');
}

/**
 * The patient search of the top bar (DESIGN.md «Maquetación», «Marco»): a field that finds a
 * patient by name from anywhere and opens their record; Ctrl+K (⌘K on a Mac) jumps to it.
 *
 * Every search is audited by the backend (@AuditedListRead), so it asks as little as possible: from
 * 3 characters, 300 ms after the last key, never for the text it already asked, and the previous
 * request is cancelled when the text changes. The text travels only in the body of the POST,
 * never in the address of the screen, in the console or anywhere else: it is a patient's name.
 * Opening a patient goes to /pacientes/:id, which holds nothing but the id.
 */
@Component({
  selector: 'app-patient-search',
  imports: [MatAutocompleteModule, MatIconModule, ReactiveFormsModule, TranslocoPipe],
  templateUrl: './patient-search.html',
  styleUrl: './patient-search.scss',
  host: { '(document:keydown)': 'onShortcut($event)' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientSearch {
  private readonly http = inject(HttpClient);
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly clinic = inject(ActiveClinic);
  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');

  /** What is typed; it holds the chosen patient for an instant when an option is picked. */
  protected readonly control = new FormControl<string | PatientSummary>('', { nonNullable: true });
  protected readonly state = signal<SearchState>(IDLE);
  protected readonly maxLength = MAX_LENGTH;
  protected readonly hintId = `patient-search-hint-${nextId++}`;
  protected readonly shortcutKey = isApplePlatform()
    ? 'layout.search.shortcutMeta'
    : 'layout.search.shortcutCtrl';
  protected readonly shortcutKeys = 'Control+K Meta+K';

  constructor() {
    this.control.valueChanges
      .pipe(
        map((value) => (typeof value === 'string' ? value.trim() : '')),
        // The same text is not asked for twice, unless the last attempt failed: the list then says
        // «Inténtalo de nuevo», and typing it again has to try again.
        distinctUntilChanged((previous, text) => previous === text && this.state() !== ERROR),
        // A new text drops both the wait and the request of the previous one.
        switchMap((text): Observable<SearchState> => {
          if (text.length === 0) {
            return of(IDLE);
          }
          if (text.length < MIN_SEARCH_CHARS) {
            return of(SHORT);
          }
          // Without an active clinic there is no list to search (a platform administrator).
          if (this.clinic.id() === null) {
            return of(IDLE);
          }
          return timer(SEARCH_DEBOUNCE_MS).pipe(
            switchMap(() => this.search(text)),
            startWith(LOADING),
          );
        }),
        takeUntilDestroyed(),
      )
      .subscribe((state) => this.state.set(state));

    // Results of one clinic are not for another one.
    effect(() => {
      this.clinic.id();
      untracked(() => this.control.setValue(''));
    });
  }

  protected displayNothing(): string {
    return '';
  }

  protected open(event: MatAutocompleteSelectedEvent): void {
    const patient = event.option.value as PatientSummary | null;
    this.control.setValue('');
    if (patient?.id) {
      void this.router.navigate(['/pacientes', patient.id]);
    }
  }

  protected onShortcut(event: KeyboardEvent): void {
    if (
      (event.ctrlKey || event.metaKey) &&
      !event.altKey &&
      !event.shiftKey &&
      event.key.toLowerCase() === 'k'
    ) {
      // Browsers use Ctrl+K for their own search bar.
      event.preventDefault();
      const input = this.field().nativeElement;
      input.focus();
      input.select();
    }
  }

  private search(text: string): Observable<SearchState> {
    return searchPatients(this.http, this.api.rootUrl, {
      pageable: { page: 0, size: MAX_RESULTS },
      body: { name: text },
    }).pipe(
      map(({ body }): SearchState => {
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
