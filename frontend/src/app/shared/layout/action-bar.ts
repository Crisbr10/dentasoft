import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * The bar with the actions of a form, fixed to the bottom of the screen while the form scrolls
 * (M00-T16). The form projects its buttons in the order they are read, so the main one («Guardar
 * cambios») goes last; the bar puts them on the right. It is a region with a name.
 *
 * It sticks to the bottom of the nearest scrolling ancestor, so it goes at the end of the form and
 * no ancestor between them may clip its overflow.
 *
 * A settings page has several blocks, each with its own save, so there the bar is not sticky
 * (`[sticky]="false"`, M00-T18): it stays at the end of its block and is no landmark, as the page
 * would otherwise have several regions with the same name.
 */
@Component({
  selector: 'app-action-bar',
  imports: [TranslocoPipe],
  template: `
    <div
      class="action-bar"
      [attr.role]="sticky() ? 'region' : null"
      [attr.aria-label]="sticky() ? (labelKey() ?? 'layout.page.actionBar' | transloco) : null"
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

    :host([data-sticky='false']) {
      position: static;
      margin-block-start: var(--ds-space-4);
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
  host: { '[attr.data-sticky]': 'sticky()' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ActionBar {
  /** Fixed to the bottom of the screen, unless it ends one of several blocks of a settings page. */
  readonly sticky = input(true);
  /** The name of the region, as a translation key; «Acciones del formulario» by default. */
  readonly labelKey = input<string | undefined>('layout.page.actionBar');
}
