import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** The widths a page may have (DESIGN.md «Maquetación»). The reading one is not here: only app-help-layout uses it. */
export type PageWidth = 'full' | 'wide' | 'form';

/**
 * The container of a screen (M00-T16). It only picks the width of the content, centred in the
 * space the shell leaves: `full` for lists and the agenda, `wide` (1280 px) for records and `form`
 * (960 px) for forms. The screens never set a width of their own; this is the only place that
 * reads `--ds-page-width-wide` and `--ds-page-width-form`.
 *
 * The blocks of a page (header, toolbar, alerts, sections) keep their own distance to what comes
 * next, so that an empty alert takes no room. It renders no heading and no landmark: the shell owns
 * `<main>` and `app-page-header` owns the h1.
 */
@Component({
  selector: 'app-page',
  template: `<ng-content />`,
  styles: `
    :host {
      display: block;
      inline-size: 100%;
      margin-inline: auto;
    }

    :host([data-width='wide']) {
      max-inline-size: var(--ds-page-width-wide);
    }

    :host([data-width='form']) {
      max-inline-size: var(--ds-page-width-form);
    }
  `,
  host: { '[attr.data-width]': 'width()' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Page {
  /** `full` (the whole space available) unless the screen is a record (`wide`) or a form (`form`). */
  readonly width = input<PageWidth>('full');
}
