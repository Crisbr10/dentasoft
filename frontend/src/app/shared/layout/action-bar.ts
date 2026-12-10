import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * The bar with the actions of a form, fixed to the bottom of the screen while the form scrolls
 * (M00-T16). The form projects its buttons in the order they are read, so the main one («Guardar
 * cambios») goes last; the bar puts them on the right. It is a region with a name.
 *
 * It sticks to the bottom of the nearest scrolling ancestor, so it goes at the end of the form and
 * no ancestor between them may clip its overflow.
 */
@Component({
  selector: 'app-action-bar',
  imports: [TranslocoPipe],
  template: `
    <div
      class="action-bar"
      role="region"
      [attr.aria-label]="labelKey() ?? 'layout.page.actionBar' | transloco"
    >
      <ng-content />
    </div>
  `,
  styles: `
    :host {
      position: sticky;
      inset-block-end: 0;
      z-index: 1;
      display: block;
      margin-block-start: var(--ds-space-6);
    }

    .action-bar {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--ds-space-2);
      padding: var(--ds-space-3) var(--ds-space-4);
      border-block-start: var(--ds-border-width) solid var(--ds-color-border-subtle);
      background: var(--ds-color-surface);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ActionBar {
  /** The name of the region, as a translation key; «Acciones del formulario» by default. */
  readonly labelKey = input<string | undefined>('layout.page.actionBar');
}
