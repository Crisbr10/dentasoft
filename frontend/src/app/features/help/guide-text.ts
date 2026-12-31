import { ChangeDetectionStrategy, Component, InjectionToken, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { GuideInline } from './guide-model';

/** Where a link to another guide opens: in its place, except in the panel beside a screen. */
export const GUIDE_LINKS_TARGET = new InjectionToken<'_self' | '_blank'>('GUIDE_LINKS_TARGET', {
  factory: () => '_self',
});

/**
 * The text of a guide with its marks and links. The text goes in `textContent` and not between the
 * tags, where the line breaks of this template would become spaces around it.
 */
@Component({
  selector: 'app-guide-text',
  imports: [RouterLink],
  template: `
    @for (node of content(); track $index) {
      @switch (node.kind) {
        @case ('text') {
          <span [textContent]="node.text"></span>
        }
        @case ('code') {
          <code [textContent]="node.text"></code>
        }
        @case ('strong') {
          <strong><app-guide-text [content]="node.content" /></strong>
        }
        @case ('em') {
          <em><app-guide-text [content]="node.content" /></em>
        }
        @case ('page') {
          <a [routerLink]="['/ayuda', node.page]" [fragment]="node.anchor" [target]="target"
            ><app-guide-text [content]="node.content"
          /></a>
        }
        @case ('site') {
          <a [href]="node.url" target="_blank" rel="noreferrer"
            ><app-guide-text [content]="node.content"
          /></a>
        }
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GuideText {
  protected readonly target = inject(GUIDE_LINKS_TARGET);
  readonly content = input.required<readonly GuideInline[]>();
}
