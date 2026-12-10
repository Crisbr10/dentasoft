import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * One label and its value in an `app-detail-grid` (M00-T16). It is a component on a `div`, as
 * Angular Material's are on a `button`, because a description list only allows `dt` and `dd`
 * grouped in a `div`: a custom element between them would break it. The label is a translation
 * key; the content is the value, and may hold a link or a tag.
 */
@Component({
  // eslint-disable-next-line @angular-eslint/component-selector -- a div keeps <dl> valid (see above)
  selector: 'div[app-detail-item]',
  imports: [TranslocoPipe],
  template: `
    <dt class="detail-item__label">{{ labelKey() | transloco }}</dt>
    <dd class="detail-item__value"><ng-content /></dd>
  `,
  styles: `
    :host {
      min-inline-size: 0;
    }

    .detail-item__label {
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-label);
    }

    .detail-item__value {
      margin: var(--ds-space-1) 0 0;
      color: var(--ds-color-text);
      font: var(--ds-font-body);
      overflow-wrap: anywhere;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DetailItem {
  /** The label of the value, as a translation key. */
  readonly labelKey = input.required<string>();
}
