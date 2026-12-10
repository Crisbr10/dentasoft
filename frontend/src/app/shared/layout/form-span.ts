import { Directive, input } from '@angular/core';

/** How wide a field of an `app-form-grid` is, in twelfths of the row. */
export type FormSpanSize = 's' | 'm' | 'l' | 'full';

/**
 * The width of a field in an `app-form-grid` (M00-T16): `span="s"` takes 3 of the 12 columns
 * (a postal code, a date, a number), `'m'` takes 6 (a name, a phone, an email), `'l'` takes 9 and
 * `'full'` takes 12 (an address, notes). A plain `span="m"` is fine: the i18n lint knows that
 * `span` holds a size, not a text (`eslint.config.js`).
 *
 * The columns of each size are fixed by the grid, which also shrinks them on narrow screens (12 to
 * 6 to 1 column); the field only says which size it is. The selector is `[span]`, as DESIGN.md
 * and AGENTS.md write it, instead of the `app` prefix the lint asks of other directives.
 */
@Directive({
  // eslint-disable-next-line @angular-eslint/directive-selector -- the API fixed by AGENTS.md is [span]
  selector: '[span]',
  host: {
    '[attr.data-span]': 'span()',
    '[style.grid-column]': '"span var(--form-span-" + span() + ")"',
  },
})
export class FormSpan {
  readonly span = input.required<FormSpanSize>();
}
