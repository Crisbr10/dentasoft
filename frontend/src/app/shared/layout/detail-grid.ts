import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** How many columns the read-only data of a record uses when there is room for them. */
export type DetailGridColumns = 2 | 3;

/**
 * The read-only data of a record, in 2 or 3 columns (M00-T16). It is a description list, so a
 * screen reader announces each value with its label. Each pair is a `DetailItem`:
 *
 * ```html
 * <app-detail-grid [columns]="3">
 *   <div app-detail-item [labelKey]="'patients.fields.phone'">{{ patient.phone }}</div>
 * </app-detail-grid>
 * ```
 *
 * The grid goes down to 2 columns below 48rem, and to one below 30rem, measured on its own width.
 */
@Component({
  selector: 'app-detail-grid',
  template: `<dl class="detail-grid" [attr.data-columns]="columns()"><ng-content /></dl>`,
  styles: `
    :host {
      display: block;
      container-type: inline-size;
      margin-block-end: var(--ds-space-4);
    }

    :host(:last-child) {
      margin-block-end: 0;
    }

    .detail-grid {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: var(--ds-space-4) var(--ds-space-6);
      margin: 0;
    }

    @container (inline-size >= 30rem) {
      .detail-grid {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }

    @container (inline-size >= 48rem) {
      .detail-grid[data-columns='3'] {
        grid-template-columns: repeat(3, minmax(0, 1fr));
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DetailGrid {
  readonly columns = input<DetailGridColumns>(2);
}
