import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * The two columns of a record (M00-T16): the main content (tabs) takes 2/3 and the summary 1/3
 * with 960 px or more for the record; with less, they stack, the main content first. The screen projects
 * them with their attribute: `splitMain` and `splitAside`. The summary is a complementary region
 * with a name.
 *
 * It is the space of the record and not the window what counts, so that opening the Help beside it
 * is enough to stack them. A 1280 px laptop leaves about 975 px next to the unfolded menu: it still
 * gets the two columns.
 */
@Component({
  selector: 'app-split-layout',
  imports: [TranslocoPipe],
  template: `
    <div class="split-layout">
      <div class="split-layout__main"><ng-content select="[splitMain]" /></div>
      <aside
        class="split-layout__aside"
        [attr.aria-label]="asideLabelKey() ?? 'layout.page.summary' | transloco"
      >
        <ng-content select="[splitAside]" />
      </aside>
    </div>
  `,
  styles: `
    :host {
      display: block;
      container-type: inline-size;
    }

    .split-layout {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: var(--ds-space-6);
    }

    @container (inline-size >= 60rem) {
      .split-layout {
        grid-template-columns: minmax(0, 2fr) minmax(0, 1fr);
        align-items: start;
      }
    }

    .split-layout__main,
    .split-layout__aside {
      min-inline-size: 0;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SplitLayout {
  /** The name of the summary, as a translation key; «Resumen» by default. */
  readonly asideLabelKey = input<string | undefined>('layout.page.summary');
}
