import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * The bar of a list, between its header and its table (M00-T16): one search field and the compact
 * filters in line with it. It is a search landmark with a name, so that screen reader users can
 * jump to it. The screen projects the pieces with their attribute:
 *
 * - `toolbarSearch`: the only search field of the list.
 * - `toolbarFilters`: the filters, which stay in line and wrap when there is no room.
 */
@Component({
  selector: 'app-list-toolbar',
  imports: [TranslocoPipe],
  template: `
    <div
      class="list-toolbar"
      role="search"
      [attr.aria-label]="labelKey() ?? 'layout.page.search' | transloco"
    >
      <div class="list-toolbar__search"><ng-content select="[toolbarSearch]" /></div>
      <div class="list-toolbar__filters"><ng-content select="[toolbarFilters]" /></div>
    </div>
  `,
  styles: `
    :host {
      display: block;
      margin-block-end: var(--ds-space-4);
    }

    :host(:last-child) {
      margin-block-end: 0;
    }

    .list-toolbar {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--ds-space-2) var(--ds-space-4);
    }

    .list-toolbar__search {
      flex: 1 1 16rem;
      min-inline-size: 0;
      max-inline-size: 28rem;
    }

    .list-toolbar__filters {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--ds-space-2) var(--ds-space-4);
    }

    .list-toolbar__search:empty,
    .list-toolbar__filters:empty {
      display: none;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ListToolbar {
  /** The name of the landmark, as a translation key; «Buscar y filtrar» by default. */
  readonly labelKey = input<string | undefined>('layout.page.search');
}
