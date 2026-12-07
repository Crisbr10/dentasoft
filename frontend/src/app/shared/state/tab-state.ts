import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslocoPipe } from '@jsverse/transloco';

import { LoadState } from './load-state';

/**
 * The states every panel that loads data goes through, so that none is left blank or broken:
 * loading, empty, failed (with «Reintentar»), forbidden and not found (M04-T06, shared since
 * M04-T07). The tab's own content is projected and
 * shown when it is ready, and also when it is empty, under the empty message, so that its actions
 * (adding the first item) stay available.
 */
@Component({
  selector: 'app-tab-state',
  imports: [
    MatButtonModule,
    NgTemplateOutlet,
    MatIconModule,
    MatProgressSpinnerModule,
    TranslocoPipe,
  ],
  template: `
    @switch (state()) {
      @case ('loading') {
        <div class="tab-state" role="status">
          <mat-spinner diameter="24" aria-hidden="true" />
          <span>{{ 'states.loading' | transloco }}</span>
        </div>
      }
      @case ('forbidden') {
        <p class="tab-state" role="status">{{ 'states.forbidden' | transloco }}</p>
      }
      @case ('notFound') {
        <p class="tab-state" role="status">{{ notFoundKey() | transloco }}</p>
      }
      @case ('failed') {
        <div class="tab-state tab-state--failed" role="alert">
          <p>{{ 'states.failed' | transloco }}</p>
          <button mat-stroked-button type="button" (click)="retry.emit()">
            <mat-icon svgIcon="refresh" />
            {{ 'states.retry' | transloco }}
          </button>
        </div>
      }
      @case ('empty') {
        <p class="tab-state" role="status">{{ emptyKey() | transloco }}</p>
        <ng-container *ngTemplateOutlet="content" />
      }
      @default {
        <ng-container *ngTemplateOutlet="content" />
      }
    }
    <ng-template #content><ng-content /></ng-template>
  `,
  styles: `
    .tab-state {
      display: flex;
      align-items: center;
      gap: var(--ds-space-2);
      margin: 0 0 var(--ds-space-4);
      color: var(--ds-color-text-secondary);
    }

    .tab-state--failed {
      flex-direction: column;
      align-items: flex-start;
      color: var(--ds-color-text);

      p {
        margin: 0;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TabState {
  readonly state = input.required<LoadState>();
  /** What to say when there is nothing yet. */
  readonly emptyKey = input('states.empty');
  /** What to say when the data does not exist (404). */
  readonly notFoundKey = input('states.notFound');
  readonly retry = output<void>();
}
