import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * What a list or a section shows when it has nothing to show (M00-T16): one message, and the
 * action that fills it («Añadir paciente») if the screen projects one. The message is announced
 * politely, as the states of `app-tab-state` are.
 */
@Component({
  selector: 'app-empty-state',
  imports: [TranslocoPipe],
  template: `
    <div class="empty-state">
      <p class="empty-state__message" role="status">{{ messageKey() | transloco }}</p>
      <div class="empty-state__action"><ng-content /></div>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }

    .empty-state {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--ds-space-4);
      padding: var(--ds-space-8) var(--ds-space-4);
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body);
      text-align: center;
    }

    .empty-state__message {
      margin: 0;
    }

    .empty-state__action:empty {
      display: none;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class EmptyState {
  /** What is missing, as a translation key. */
  readonly messageKey = input.required<string>();
}
