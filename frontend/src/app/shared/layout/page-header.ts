import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * The head of every screen (M00-T16): the only h1 of the page, with what DESIGN.md «Maquetación»
 * puts around it. Each slot is filled by projecting an element with its attribute, and a slot
 * nobody fills takes no room:
 *
 * - `pageBreadcrumbs`: the breadcrumbs of a record, above the title (links; the component wraps
 *   them in a navigation named «Migas de pan»).
 * - `pageTags`: status tags next to the title.
 * - `pageMeta`: the key data in one line, under the title.
 * - `pageActions`: the actions on the right, the main one last, and the «Más» menu if any.
 *
 * `count` is the number of results of a list, shown next to the title.
 */
@Component({
  selector: 'app-page-header',
  imports: [TranslocoPipe],
  template: `
    <header class="page-header">
      <nav
        class="page-header__breadcrumbs"
        [attr.aria-label]="'layout.page.breadcrumbs' | transloco"
      >
        <ng-content select="[pageBreadcrumbs]" />
      </nav>
      <div class="page-header__row">
        <div class="page-header__main">
          <div class="page-header__heading">
            <h1 class="page-header__title">{{ title() }}</h1>
            @if (count() !== null) {
              <span class="page-header__count">
                {{
                  (count() === 1 ? 'layout.page.resultsOne' : 'layout.page.results')
                    | transloco: { count: formattedCount() }
                }}
              </span>
            }
            <div class="page-header__tags"><ng-content select="[pageTags]" /></div>
          </div>
          <div class="page-header__meta"><ng-content select="[pageMeta]" /></div>
        </div>
        <div
          class="page-header__actions"
          role="group"
          [attr.aria-label]="'layout.page.actions' | transloco"
        >
          <ng-content select="[pageActions]" />
        </div>
      </div>
    </header>
  `,
  styles: `
    :host {
      display: block;
      margin-block-end: var(--ds-space-6);
    }

    :host(:last-child) {
      margin-block-end: 0;
    }

    .page-header__breadcrumbs {
      margin-block-end: var(--ds-space-2);
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body-small);
    }

    .page-header__row {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--ds-space-2) var(--ds-space-4);
    }

    .page-header__main {
      flex: 1 1 20rem;
      min-inline-size: 0;
    }

    .page-header__heading {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--ds-space-2) var(--ds-space-3);
    }

    .page-header__title {
      margin: 0;
      color: var(--ds-color-text);
      font: var(--page-header-title-font, var(--ds-font-page-title));
      overflow-wrap: anywhere;
    }

    .page-header__count {
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body);
    }

    .page-header__tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--ds-space-2);
    }

    .page-header__meta {
      margin-block-start: var(--ds-space-1);
      color: var(--ds-color-text-secondary);
      font: var(--page-header-meta-font, var(--ds-font-body));
    }

    .page-header__actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--ds-space-2);
    }

    // A slot nobody fills takes no room, and its landmark or group is not announced.
    .page-header__breadcrumbs:empty,
    .page-header__tags:empty,
    .page-header__meta:empty,
    .page-header__actions:empty {
      display: none;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PageHeader {
  /** The title of the screen, already translated (it may be a patient's name). */
  readonly title = input.required<string>();
  /** The number of results of a list; nothing is shown while it is `null`. */
  readonly count = input<number | null>(null);

  /** The number with the thousands separator of es-ES, as DESIGN.md asks for numbers. */
  protected readonly formattedCount = computed(() => (this.count() ?? 0).toLocaleString('es-ES'));
}
