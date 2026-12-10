import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { chooseConsentPurpose } from '../../api/fn/consent-purposes-controller/choose-consent-purpose';
import { listConsentPurposes } from '../../api/fn/consent-purposes-controller/list-consent-purposes';
import { PurposeDetails } from '../../api/models/purpose-details';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormSection } from '../../shared/layout/form-section';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { ConsentPurpose } from './consent-purpose';

/**
 * The consent purposes the clinic offers (M04-T07, ADR 0031): the closed list, each one offered or
 * not. Stopping a purpose keeps every consent: no new one is granted and the clinic writes to
 * nobody for it, and offering it again lets each patient's last record decide again. Both changes
 * are confirmed first, saying so.
 */
@Component({
  selector: 'app-consent-purposes',
  imports: [Alert, FailureMessage, FormSection, MatButtonModule, TabState, TranslocoPipe],
  template: `
    <app-form-section [level]="3" [title]="'privacy.offered.title' | transloco">
      <p class="privacy-block__hint">{{ 'privacy.offered.intro' | transloco }}</p>

      <app-tab-state [state]="state()" (retry)="load()">
        <table class="privacy-table">
          <caption class="privacy-table__caption">
            {{
              'privacy.offered.caption' | transloco
            }}
          </caption>
          <thead>
            <tr>
              <th [attr.scope]="'col'">{{ 'privacy.offered.purpose' | transloco }}</th>
              <th [attr.scope]="'col'">{{ 'privacy.offered.status' | transloco }}</th>
              <th [attr.scope]="'col'">
                <span class="cdk-visually-hidden">{{ 'privacy.offered.actions' | transloco }}</span>
              </th>
            </tr>
          </thead>
          <tbody>
            @for (item of purposes(); track item.purpose) {
              <tr [attr.data-purpose]="item.purpose">
                <th [attr.scope]="'row'">{{ 'privacy.purposes.' + item.purpose | transloco }}</th>
                <td>
                  <span
                    class="privacy-badge"
                    [class.privacy-badge--success]="item.offered"
                    [class.privacy-badge--muted]="!item.offered"
                  >
                    {{ (item.offered ? 'privacy.offered.yes' : 'privacy.offered.no') | transloco }}
                  </span>
                </td>
                <td class="privacy-table__actions">
                  <button
                    mat-stroked-button
                    type="button"
                    [disabled]="busy()"
                    (click)="choose(item, !item.offered)"
                  >
                    {{
                      (item.offered ? 'privacy.offered.stop' : 'privacy.offered.offer') | transloco
                    }}
                  </button>
                </td>
              </tr>
            }
          </tbody>
        </table>
        <app-failure-message [failure]="failure()" />
      </app-tab-state>
      <app-alert kind="success">
        @if (outcome(); as outcome) {
          {{ outcome.key | transloco: { purpose: outcome.purpose } }}
        }
      </app-alert>
    </app-form-section>
  `,
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConsentPurposes implements OnInit {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly transloco = inject(TranslocoService);

  protected readonly state = signal<LoadState>('loading');
  protected readonly purposes = signal<readonly PurposeDetails[]>([]);
  protected readonly busy = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly outcome = signal<{ key: string; purpose: string } | null>(null);

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    try {
      this.purposes.set(await this.api.invoke(listConsentPurposes, {}));
      this.state.set('ready');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  /** Offers the purpose, or stops offering it, once the administrator confirms what it means. */
  protected async choose(item: PurposeDetails, offered: boolean): Promise<void> {
    const purpose = item.purpose as ConsentPurpose;
    const name = this.transloco.translate(`privacy.purposes.${purpose}`);
    const change = offered ? 'offer' : 'stop';
    const confirmed = await confirm(this.dialog, {
      titleKey: `privacy.offered.confirm.${change}.title`,
      messageKey: `privacy.offered.confirm.${change}.message`,
      messageParams: { purpose: name },
      confirmKey: `privacy.offered.confirm.${change}.action`,
    });
    if (!confirmed) {
      return;
    }
    this.busy.set(true);
    this.failure.set(null);
    this.outcome.set(null);
    try {
      this.purposes.set(
        await this.api.invoke(chooseConsentPurpose, { body: { purpose, offered } }),
      );
      this.outcome.set({ key: `privacy.offered.${change}Done`, purpose: name });
    } catch (error) {
      this.failure.set(toActionFailure(error));
    } finally {
      this.busy.set(false);
    }
  }
}
