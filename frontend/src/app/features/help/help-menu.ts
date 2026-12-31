import { ChangeDetectionStrategy, Component, inject, output } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { GUIDE } from './guide';

/** Every written guide, by section: the left column of a page, and a dialog on a narrow screen. */
@Component({
  selector: 'app-help-menu',
  imports: [RouterLink, RouterLinkActive, TranslocoPipe],
  template: `
    <nav class="help-menu" [attr.aria-label]="'help.menu.label' | transloco">
      @for (section of sections; track section.id) {
        <p class="help-menu__title">{{ section.title }}</p>
        <ul class="help-menu__list" role="list">
          @for (page of section.pages; track page.slug) {
            <li>
              <a
                class="help-menu__link"
                routerLinkActive="help-menu__link--active"
                ariaCurrentWhenActive="page"
                [routerLink]="['/ayuda', page.slug]"
                (click)="chosen.emit()"
                >{{ page.title }}</a
              >
            </li>
          }
        </ul>
      }
    </nav>
  `,
  styles: `
    .help-menu {
      padding-block: var(--ds-space-4);
    }

    .help-menu__title {
      margin: 0;
      padding: var(--ds-space-2) var(--ds-space-4);
      font: var(--ds-font-label);
      font-weight: var(--ds-font-weight-semibold);
    }

    .help-menu__list {
      margin: 0 0 var(--ds-space-3);
      padding: 0;
      list-style: none;
    }

    .help-menu__link {
      display: block;
      padding: var(--ds-space-2) var(--ds-space-4);
      border-inline-start: 3px solid transparent;
      color: var(--ds-color-text);
      font: var(--ds-font-body-small);
      text-decoration: none;
    }

    .help-menu__link:hover {
      background: var(--ds-color-surface-muted);
      color: var(--ds-color-text);
    }

    .help-menu__link:focus-visible {
      outline-offset: calc(-1 * var(--ds-focus-ring-width));
    }

    .help-menu__link--active {
      border-inline-start-color: var(--ds-color-primary);
      background: var(--ds-color-primary-subtle);
      color: var(--ds-color-primary);
      font-weight: var(--ds-font-weight-medium);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpMenu {
  protected readonly sections = inject(GUIDE).sections;
  /** A guide was chosen, also if it is the open one. */
  readonly chosen = output<void>();
}
