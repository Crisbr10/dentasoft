import { ChangeDetectionStrategy, Component } from '@angular/core';

/**
 * The «Ajustes» page type of DESIGN.md (M00-T18): the menu of sections on the left and the open
 * section on the right, inside an `app-page`. The page projects its menu (a named `<nav>`) with the
 * `settingsMenu` attribute and the section as the rest of the content.
 *
 * The menu is as wide as the app's side menu and the section as wide as a form, so the sections
 * never set a width of their own. On a narrow container the menu goes above the section. It adds
 * no heading and no landmark: the menu brings its `<nav>` and `app-page-header` the h1.
 */
@Component({
  selector: 'app-settings-layout',
  template: `
    <div class="settings">
      <div class="settings__menu"><ng-content select="[settingsMenu]" /></div>
      <div class="settings__content"><ng-content /></div>
    </div>
  `,
  styles: `
    :host {
      display: block;
      container-type: inline-size;
    }

    .settings {
      display: grid;
      grid-template-columns: var(--ds-sidebar-width) minmax(0, var(--ds-page-width-form));
      gap: var(--ds-space-6);
      align-items: start;
    }

    @container (inline-size < 48rem) {
      .settings {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SettingsLayout {}
