import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormControl,
  ReactiveFormsModule,
  ValidationErrors,
} from '@angular/forms';
import { MatAutocompleteModule } from '@angular/material/autocomplete';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';
import { map, switchMap } from 'rxjs';

import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { PatientSummary } from '../../api/models/patient-summary';
import {
  IDLE,
  MAX_LENGTH,
  MIN_SEARCH_CHARS,
  PatientLookup,
} from '../../core/search/patient-lookup';
import { ControlError } from '../../shared/forms/control-error';
import { classifyPatientQuery } from '../patients/patient-query';

/** The patient chosen, or the text typed while none is. */
export type PatientChoice = PatientSummary | string | null;

/** A text is not a patient: one of the list has to be chosen. */
export function chosenPatient(control: AbstractControl<PatientChoice>): ValidationErrors | null {
  const { value } = control;
  return typeof value === 'string' && value.trim() !== '' ? { chosenPatient: true } : null;
}

/** A name is searched from 3 characters; a document, a telephone or a record number, whole. */
function criteriaOf(text: string): PatientSearchRequest | null {
  const criteria = classifyPatientQuery(text);
  return criteria.name !== undefined && criteria.name.length < MIN_SEARCH_CHARS ? null : criteria;
}

/**
 * The field that chooses a patient of the clinic, by what the search of «Pacientes» takes: name,
 * document, telephone or record number. The list shows the name and the record number, and nothing
 * else of the patient. Only active patients come: a deactivated one gets no appointments.
 */
@Component({
  selector: 'app-patient-field',
  imports: [
    ControlError,
    MatAutocompleteModule,
    MatFormFieldModule,
    MatInputModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    @let current = state();
    <mat-form-field class="patient-field">
      <mat-label>{{ 'agenda.give.patient' | transloco }}</mat-label>
      <input
        matInput
        autocomplete="off"
        autocorrect="off"
        spellcheck="false"
        required
        [attr.maxlength]="maxLength"
        [formControl]="control()"
        [matAutocomplete]="results"
      />
      <mat-hint>{{ 'agenda.give.patientHint' | transloco }}</mat-hint>
      <mat-error>
        @if (control().hasError('chosenPatient')) {
          {{ 'agenda.give.choosePatient' | transloco }}
        } @else {
          <app-control-error [control]="control()" />
        }
      </mat-error>
    </mat-form-field>
    <mat-autocomplete
      #results="matAutocomplete"
      autoActiveFirstOption
      [aria-label]="'agenda.give.patient' | transloco"
      [displayWith]="nameOf"
    >
      @switch (current.kind) {
        @case ('short') {
          <mat-option disabled>{{ 'layout.search.tooShort' | transloco }}</mat-option>
        }
        @case ('loading') {
          <mat-option disabled>{{ 'layout.search.loading' | transloco }}</mat-option>
        }
        @case ('error') {
          <mat-option disabled>{{ 'layout.search.error' | transloco }}</mat-option>
        }
        @case ('results') {
          @for (patient of current.patients; track patient.id) {
            <mat-option [value]="patient">
              {{ nameOf(patient) }}
              <span class="patient-field__record">
                {{ 'layout.search.record' | transloco: { number: patient.recordNumber } }}
              </span>
            </mat-option>
          } @empty {
            <mat-option disabled>{{ 'layout.search.empty' | transloco }}</mat-option>
          }
          @if (current.more && current.patients.length > 0) {
            <mat-option disabled>{{ 'layout.search.more' | transloco }}</mat-option>
          }
        }
      }
    </mat-autocomplete>
  `,
  styles: `
    :host {
      display: block;
    }

    .patient-field {
      inline-size: 100%;
    }

    .patient-field__record {
      margin-inline-start: var(--ds-space-2);
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-caption);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientField {
  private readonly lookup = inject(PatientLookup);
  private readonly transloco = inject(TranslocoService);

  readonly control = input.required<FormControl<PatientChoice>>();

  protected readonly maxLength = MAX_LENGTH;
  protected readonly state = toSignal(
    toObservable(this.control).pipe(
      switchMap((control) =>
        this.lookup.results(
          control.valueChanges.pipe(
            map((value) => (typeof value === 'string' ? value.trim() : '')),
          ),
          criteriaOf,
        ),
      ),
    ),
    { initialValue: IDLE },
  );

  protected readonly nameOf = (choice: PatientChoice): string =>
    choice === null || typeof choice === 'string'
      ? (choice ?? '')
      : this.transloco.translate('layout.search.patient', {
          family: choice.familyName,
          given: choice.givenName,
        });
}
