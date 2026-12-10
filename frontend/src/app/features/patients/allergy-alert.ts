import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { TranslocoPipe } from '@jsverse/transloco';

import { AllergyDetails } from '../../api/models/allergy-details';
import { PatientClinicalDetails } from '../../api/models/patient-clinical-details';
import { Alert } from '../../shared/layout/alert';
import { LoadState } from '../../shared/state/load-state';

/**
 * What the clinician must see before treating the patient, in the strip of alerts of the record:
 * - severe allergies, as an error;
 * - «Alergias: no consta» when nobody has asked yet, as a warning: for the dentist it matters as
 *   much as an allergy;
 * - allergies whose severity was not recorded, also as a warning;
 * - the rest of the allergies, or «Sin alergias conocidas», as plain text.
 * If the allergies could not be loaded it says so, as an error, never shows nothing: an empty
 * header would read as «no allergies». Each notice is an `app-alert` (colour, box and role are the
 * layout system's) and static, with no blinking; each has its lead-in in words, never colour alone.
 */
@Component({
  selector: 'app-allergy-alert',
  imports: [Alert, MatButtonModule, TranslocoPipe],
  template: `
    <section class="allergy-alert" [attr.aria-label]="'patients.alert.label' | transloco">
      @switch (state()) {
        @case ('loading') {
          <p class="allergy-alert__quiet" role="status">
            {{ 'patients.alert.loading' | transloco }}
          </p>
        }
        @case ('ready') {
          @if (severe().length > 0) {
            <app-alert kind="error">
              <p class="allergy-alert__text">
                <strong>{{ 'patients.alert.severe' | transloco }}</strong>
                {{ names(severe()) }}
              </p>
            </app-alert>
          }
          @if (unknownStatus()) {
            <app-alert kind="warning">
              <p class="allergy-alert__text">
                <strong>{{ 'patients.alert.unknown' | transloco }}</strong>
                {{ 'patients.alert.unknownDetail' | transloco }}
              </p>
            </app-alert>
          }
          @if (unknownSeverity().length > 0) {
            <app-alert kind="warning">
              <p class="allergy-alert__text">
                <strong>{{ 'patients.alert.unknownSeverity' | transloco }}</strong>
                {{ names(unknownSeverity()) }}
              </p>
            </app-alert>
          }
          @if (others().length > 0) {
            <p class="allergy-alert__quiet">
              {{ 'patients.alert.others' | transloco }} {{ names(others()) }}
            </p>
          }
          @if (noKnownAllergies()) {
            <p class="allergy-alert__quiet">{{ 'patients.alert.none' | transloco }}</p>
          }
        }
        @default {
          <app-alert kind="error">
            <p class="allergy-alert__text">
              <strong>{{ 'patients.alert.failed' | transloco }}</strong>
              {{ 'patients.alert.failedDetail' | transloco }}
            </p>
            @if (state() === 'failed') {
              <button mat-button type="button" (click)="retry.emit()">
                {{ 'states.retry' | transloco }}
              </button>
            }
          </app-alert>
        }
      }
    </section>
  `,
  styles: `
    :host {
      display: block;
      margin-block-end: var(--ds-space-4);
    }

    // The notices keep their own distance (app-alert); the lines of plain text follow it.
    .allergy-alert__text {
      margin: 0;
    }

    .allergy-alert__quiet {
      margin: 0 0 var(--ds-space-4);
      color: var(--ds-color-text-secondary);

      &:last-child {
        margin: 0;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AllergyAlert {
  readonly clinical = input<PatientClinicalDetails | null>(null);
  readonly state = input.required<LoadState>();
  readonly retry = output<void>();

  private readonly allergies = computed(() => this.clinical()?.allergies ?? []);

  protected readonly severe = computed(() =>
    this.allergies().filter((allergy) => allergy.severity === 'SEVERE'),
  );
  protected readonly unknownSeverity = computed(() =>
    this.allergies().filter((allergy) => (allergy.severity ?? 'UNKNOWN') === 'UNKNOWN'),
  );
  protected readonly others = computed(() =>
    this.allergies().filter(
      (allergy) => allergy.severity === 'MILD' || allergy.severity === 'MODERATE',
    ),
  );
  /** Nobody has recorded whether the patient has allergies. */
  protected readonly unknownStatus = computed(
    () => (this.clinical()?.allergyStatus ?? 'UNKNOWN') === 'UNKNOWN',
  );
  protected readonly noKnownAllergies = computed(
    () => this.clinical()?.allergyStatus === 'NO_KNOWN_ALLERGIES',
  );

  protected names(allergies: readonly AllergyDetails[]): string {
    return allergies.map((allergy) => allergy.substance ?? '').join(', ');
  }
}
