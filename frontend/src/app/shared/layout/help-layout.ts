import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * The columns of a page of the Help (DESIGN.md «Maquetación», «Ayuda»): every guide on the left
 * (`helpMenu`), the guide in the middle, as wide as a text is comfortable to read, and what is on
 * the page on the right (`helpAside`). It is a text to read and not a screen to work with, so its
 * type is larger (DESIGN.md «Typography», `reading-*`), also in the shared components inside.
 *
 * As the room shrinks the right column goes first, and then the left one, whose place takes the
 * button projected as `helpMenuButton`. On paper only the guide is left.
 */
@Component({
  selector: 'app-help-layout',
  template: `
    <div class="help-layout">
      <div class="help-layout__menu"><ng-content select="[helpMenu]" /></div>
      <main class="help-layout__content" tabindex="-1">
        <div class="help-layout__menu-button"><ng-content select="[helpMenuButton]" /></div>
        <ng-content />
      </main>
      <div class="help-layout__aside"><ng-content select="[helpAside]" /></div>
    </div>
  `,
  styles: `
    :host {
      display: block;
      container-type: inline-size;
    }

    .help-layout {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      align-items: start;
      background: var(--ds-color-surface);
    }

    .help-layout__menu,
    .help-layout__aside {
      display: none;
      position: sticky;
      inset-block-start: var(--ds-topbar-height);
      box-sizing: border-box;
      max-block-size: calc(100dvh - var(--ds-topbar-height));
      overflow-y: auto;
    }

    .help-layout__menu {
      block-size: calc(100dvh - var(--ds-topbar-height));
      border-inline-end: var(--ds-border-width) solid var(--ds-color-border-subtle);
      background: var(--ds-color-background);
    }

    .help-layout__content {
      box-sizing: border-box;
      scroll-margin-block-start: var(--ds-topbar-height);
      inline-size: 100%;
      max-inline-size: calc(var(--ds-page-width-reading) + 2 * var(--ds-space-4));
      margin-inline: auto;
      padding: var(--ds-space-6) var(--ds-space-4) var(--ds-space-8);
      font: var(--ds-font-reading-body);
      --page-header-title-font: var(--ds-font-reading-title);
      --page-header-meta-font: var(--ds-font-reading-body);
      --alert-font: var(--ds-font-reading-body);
      --guide-section-font: var(--ds-font-reading-section-title);
      --guide-subsection-font: var(--ds-font-reading-subsection-title);
    }

    .help-layout__content:focus {
      outline: none;
    }

    .help-layout__menu-button {
      margin-block-end: var(--ds-space-4);
    }

    .help-layout__aside {
      padding: var(--ds-space-6) var(--ds-space-4);
    }

    @container (inline-size >= 60rem) {
      .help-layout {
        grid-template-columns: var(--ds-sidebar-width) minmax(0, 1fr);
      }

      .help-layout__menu {
        display: block;
      }

      .help-layout__menu-button {
        display: none;
      }
    }

    @container (inline-size >= 75rem) {
      .help-layout {
        grid-template-columns: var(--ds-sidebar-width) minmax(0, 1fr) 14rem;
      }

      .help-layout__aside {
        display: block;
      }
    }

    @media print {
      .help-layout {
        display: block;
      }

      .help-layout__menu,
      .help-layout__menu-button,
      .help-layout__aside {
        display: none;
      }

      .help-layout__content {
        max-inline-size: none;
        padding: 0;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpLayout {}
