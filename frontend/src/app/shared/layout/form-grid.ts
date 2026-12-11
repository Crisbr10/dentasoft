import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * The grid of 12 columns of a form (M00-T16). Each field says how wide it is with the `FormSpan`
 * directive: `<mat-form-field [span]="'m'">`. Fields without a size take the whole row.
 *
 * On narrower containers the grid goes from 12 to 6 columns (below 40rem) and then to a single
 * one (below 28rem), and the sizes shrink with it: the container decides, not the viewport, so a
 * form in a dialog or next to the menu adapts the same way. The widths of each size at each step
 * live here, as `--form-span-*` properties that the fields read.
 */
@Component({
  selector: 'app-form-grid',
  template: `<div class="form-grid"><ng-content /></div>`,
  styles: `
    :host {
      display: block;
      container-type: inline-size;
    }

    .form-grid {
      display: grid;
      grid-template-columns: repeat(12, minmax(0, 1fr));
      gap: var(--ds-space-4);
      // A field with a long hint does not stretch the box of the one beside it.
      align-items: start;

      // The columns that each size takes, in the grid of 12 columns.
      --form-span-s: 3;
      --form-span-m: 6;
      --form-span-l: 9;
      --form-span-full: 12;
    }

    // Fields without a size.
    .form-grid > :not([data-span]) {
      grid-column: 1 / -1;
    }

    @container (inline-size < 40rem) {
      .form-grid {
        grid-template-columns: repeat(6, minmax(0, 1fr));
        --form-span-s: 3;
        --form-span-m: 6;
        --form-span-l: 6;
        --form-span-full: 6;
      }
    }

    @container (inline-size < 28rem) {
      .form-grid {
        grid-template-columns: minmax(0, 1fr);
        --form-span-s: 1;
        --form-span-m: 1;
        --form-span-l: 1;
        --form-span-full: 1;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FormGrid {}
