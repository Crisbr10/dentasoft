import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { getPatientClinicalHistory } from '../../api/fn/patient-clinical-controller/get-patient-clinical-history';
import { ClinicalHistory } from '../../api/models/clinical-history';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';

/**
 * Every version of the medical history and of the allergies, loaded only when the
 * user asks for it (it is a read of clinical data, and the backend audits it). Nothing clinical is
 * overwritten: a withdrawn allergy stays here with its reason.
 */
@Component({
  selector: 'app-clinical-changes',
  imports: [DatePipe, MatButtonModule, TabState, TranslocoPipe],
  template: `
    <section class="clinical-history" [attr.aria-labelledby]="'clinical-history-title'">
      <h2 id="clinical-history-title">{{ 'patients.clinical.changes.title' | transloco }}</h2>
      @if (state() === null) {
        <button mat-stroked-button type="button" (click)="load()">
          {{ 'patients.clinical.changes.show' | transloco }}
        </button>
      } @else {
        <app-tab-state
          [notFoundKey]="'patients.recordNotFound'"
          [state]="state()!"
          [emptyKey]="'patients.clinical.changes.empty'"
          (retry)="load()"
        >
          @if (history(); as history) {
            @if (history.allergies?.length) {
              <table class="clinical-history__table">
                <caption>
                  {{
                    'patients.clinical.changes.allergies' | transloco
                  }}
                </caption>
                <thead>
                  <tr>
                    <th [attr.scope]="'col'">{{ 'patients.clinical.changes.when' | transloco }}</th>
                    <th [attr.scope]="'col'">
                      {{ 'patients.clinical.allergies.substance' | transloco }}
                    </th>
                    <th [attr.scope]="'col'">
                      {{ 'patients.clinical.changes.change' | transloco }}
                    </th>
                    <th [attr.scope]="'col'">
                      {{ 'patients.clinical.allergies.severity' | transloco }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (
                    version of history.allergies;
                    track version.allergyId + '-' + version.version
                  ) {
                    <tr>
                      <td class="clinical-history__date">
                        {{ version.recordedAt | date: 'dd/MM/yyyy HH:mm' }}
                      </td>
                      <th [attr.scope]="'row'">{{ version.substance }}</th>
                      <td>
                        {{ 'patients.clinical.changes.kinds.' + version.change | transloco }}
                        @if (version.withdrawalReason) {
                          ({{
                            'patients.clinical.allergies.withdrawal.reasons.' +
                              version.withdrawalReason | transloco
                          }})
                        }
                      </td>
                      <td>
                        {{ 'patients.severity.' + (version.severity ?? 'UNKNOWN') | transloco }}
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            }
            @if (history.medicalHistory?.length) {
              <table class="clinical-history__table">
                <caption>
                  {{
                    'patients.clinical.changes.medicalHistory' | transloco
                  }}
                </caption>
                <thead>
                  <tr>
                    <th [attr.scope]="'col'">{{ 'patients.clinical.changes.when' | transloco }}</th>
                    <th [attr.scope]="'col'">
                      {{ 'patients.clinical.changes.change' | transloco }}
                    </th>
                    <th [attr.scope]="'col'">
                      {{ 'patients.clinical.history.conditions' | transloco }}
                    </th>
                    <th [attr.scope]="'col'">
                      {{ 'patients.clinical.history.medications' | transloco }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (version of history.medicalHistory; track version.version) {
                    <tr>
                      <th [attr.scope]="'row'" class="clinical-history__date">
                        {{ version.recordedAt | date: 'dd/MM/yyyy HH:mm' }}
                      </th>
                      <td>
                        {{ 'patients.clinical.changes.kinds.' + version.change | transloco }}
                        @if (version.noKnownAllergiesConfirmedAt) {
                          · {{ 'patients.alert.none' | transloco }}
                        }
                      </td>
                      <td class="clinical-history__text">{{ version.conditions }}</td>
                      <td class="clinical-history__text">{{ version.medications }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            }
          }
        </app-tab-state>
      }
    </section>
  `,
  styles: `
    .clinical-history {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--ds-space-3);

      h2 {
        margin: 0;
        font: var(--ds-font-section-title);
      }
    }

    .clinical-history__table {
      inline-size: 100%;
      margin-block-end: var(--ds-space-4);
      border-collapse: collapse;
      border: var(--ds-border-width) solid var(--ds-color-border-subtle);
      background: var(--ds-color-surface);

      caption {
        padding-block-end: var(--ds-space-2);
        text-align: start;
        font: var(--ds-font-subsection-title);
      }

      th,
      td {
        padding: var(--ds-space-2) var(--ds-space-3);
        border-block-end: var(--ds-border-width) solid var(--ds-color-border-subtle);
        text-align: start;
        vertical-align: top;
      }

      thead th {
        background: var(--ds-color-surface-muted);
        font: var(--ds-font-label);
      }

      tbody th {
        font-weight: var(--ds-font-weight-regular);
      }
    }

    .clinical-history__date {
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }

    .clinical-history__text {
      white-space: pre-line;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ClinicalChanges {
  private readonly api = inject(Api);

  readonly patientId = input.required<string>();
  /** Changes with every change to the clinical data: an open history loads again. */
  readonly revision = input(0);

  /** Null until the user asks for the history. */
  protected readonly state = signal<LoadState | null>(null);
  protected readonly history = signal<ClinicalHistory | null>(null);

  constructor() {
    effect(() => {
      this.revision();
      untracked(() => {
        if (this.state() !== null) {
          void this.load();
        }
      });
    });
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    try {
      const history = await this.api.invoke(getPatientClinicalHistory, {
        patientId: this.patientId(),
      });
      this.history.set(history);
      const empty = !history.allergies?.length && !history.medicalHistory?.length;
      this.state.set(empty ? 'empty' : 'ready');
    } catch (error) {
      this.history.set(null);
      this.state.set(failedState(error));
    }
  }
}
