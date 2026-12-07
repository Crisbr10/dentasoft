import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';

import { AllergyDetails } from '../../api/models/allergy-details';
import { PatientClinicalDetails } from '../../api/models/patient-clinical-details';
import { LoadState } from '../../shared/state/load-state';

/**
 * What the clinician must see before treating the patient, at the top of the record:
 * - severe allergies, in the error colour;
 * - «Alergias: no consta» when nobody has asked yet, in the warning colour: for the dentist it
 *   matters as much as an allergy;
 * - allergies whose severity was not recorded, also as a warning;
 * - the rest of the allergies, or «Sin alergias conocidas», as plain text.
 * If the allergies could not be loaded it says so, never shows nothing: an empty header would read
 * as «no allergies». Static, with no blinking; each alert has its title, never colour alone.
 */
@Component({
  selector: 'app-allergy-alert',
  imports: [MatButtonModule, MatIconModule, TranslocoPipe],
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
            <div class="allergy-alert__box allergy-alert__box--error">
              <mat-icon svgIcon="error" aria-hidden="true" />
              <p>
                <strong>{{ 'patients.alert.severe' | transloco }}</strong>
                {{ names(severe()) }}
              </p>
            </div>
          }
          @if (unknownStatus()) {
            <div class="allergy-alert__box allergy-alert__box--warning">
              <mat-icon svgIcon="warning" aria-hidden="true" />
              <p>
                <strong>{{ 'patients.alert.unknown' | transloco }}</strong>
                {{ 'patients.alert.unknownDetail' | transloco }}
              </p>
            </div>
          }
          @if (unknownSeverity().length > 0) {
            <div class="allergy-alert__box allergy-alert__box--warning">
              <mat-icon svgIcon="warning" aria-hidden="true" />
              <p>
                <strong>{{ 'patients.alert.unknownSeverity' | transloco }}</strong>
                {{ names(unknownSeverity()) }}
              </p>
            </div>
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
          <div class="allergy-alert__box allergy-alert__box--warning" role="alert">
            <mat-icon svgIcon="warning" aria-hidden="true" />
            <div>
              <p>
                <strong>{{ 'patients.alert.failed' | transloco }}</strong>
                {{ 'patients.alert.failedDetail' | transloco }}
              </p>
              @if (state() === 'failed') {
                <button mat-button type="button" (click)="retry.emit()">
                  {{ 'states.retry' | transloco }}
                </button>
              }
            </div>
          </div>
        }
      }
    </section>
  `,
  styles: `
    .allergy-alert {
      display: flex;
      flex-direction: column;
      gap: var(--ds-space-2);
      margin-block: var(--ds-space-3);
    }

    .allergy-alert__box {
      display: flex;
      align-items: flex-start;
      gap: var(--ds-space-2);
      padding: var(--ds-space-2) var(--ds-space-3);
      border: var(--ds-border-width) solid;
      border-radius: var(--ds-radius-sm);
      color: var(--ds-color-text);

      p {
        margin: 0;
      }

      mat-icon {
        flex: none;
      }
    }

    .allergy-alert__box--error {
      border-color: var(--ds-color-error);
      background: var(--ds-color-error-subtle);

      mat-icon {
        color: var(--ds-color-error);
      }
    }

    .allergy-alert__box--warning {
      border-color: var(--ds-color-warning);
      background: var(--ds-color-warning-subtle);

      mat-icon {
        color: var(--ds-color-warning);
      }
    }

    .allergy-alert__quiet {
      margin: 0;
      color: var(--ds-color-text-secondary);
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
