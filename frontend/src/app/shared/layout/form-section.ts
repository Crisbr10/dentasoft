import { ChangeDetectionStrategy, Component, input } from '@angular/core';

export type FormSectionLevel = 2 | 3 | 4;

let nextId = 0;

/**
 * A section of a form, with its title (M00-T16). The title is an h2 by default, and `level` lowers
 * it to h3 or h4 when the section sits inside another one, so that the headings of the page never
 * skip a level (the h1 is the page's). The section is a region named by its own heading.
 */
@Component({
  selector: 'app-form-section',
  template: `
    <section class="form-section" [attr.aria-labelledby]="headingId">
      @switch (level()) {
        @case (3) {
          <h3 class="form-section__title" [id]="headingId">{{ title() }}</h3>
        }
        @case (4) {
          <h4 class="form-section__title" [id]="headingId">{{ title() }}</h4>
        }
        @default {
          <h2 class="form-section__title" [id]="headingId">{{ title() }}</h2>
        }
      }
      <ng-content />
    </section>
  `,
  styles: `
    :host {
      display: block;
      // Sections are 32 px apart (DESIGN.md «Layout»).
      margin-block-end: var(--ds-space-8);
    }

    :host(:last-child) {
      margin-block-end: 0;
    }

    .form-section__title {
      margin: 0 0 var(--ds-space-4);
      color: var(--ds-color-text);
      font: var(--ds-font-section-title);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FormSection {
  /** The title of the section, already translated. */
  readonly title = input.required<string>();
  /** The level of the heading: 2 for a section of the page, 3 or 4 for one inside another. */
  readonly level = input<FormSectionLevel>(2);

  protected readonly headingId = `form-section-title-${nextId++}`;
}
