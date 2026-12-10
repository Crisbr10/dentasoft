import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { SettingsLayout } from '../../shared/layout/settings-layout';

import { ConfigurationSections } from './configuration-sections';

/**
 * The configuration area, a settings page (M00-T18): the menu of the sections the user sees, and
 * the open section. While a block of the section has unsaved changes, the browser asks before
 * closing or reloading the page (the routes ask before leaving the section).
 */
@Component({
  selector: 'app-configuration-layout',
  imports: [
    MatIconModule,
    MatListModule,
    Page,
    PageHeader,
    SettingsLayout,
    RouterLink,
    RouterLinkActive,
    RouterOutlet,
    TranslocoPipe,
  ],
  template: `
    <app-page width="wide">
      <app-page-header [title]="'configuration.title' | transloco" />
      <app-settings-layout>
        <nav settingsMenu [attr.aria-label]="'configuration.menu' | transloco">
          <mat-nav-list>
            @for (section of sections.visible(); track section.id) {
              <a
                mat-list-item
                [routerLink]="section.path"
                routerLinkActive
                ariaCurrentWhenActive="page"
                #link="routerLinkActive"
                [activated]="link.isActive"
              >
                <mat-icon matListItemIcon [svgIcon]="section.icon" />
                <span matListItemTitle>{{ section.labelKey | transloco }}</span>
                @if (section.access === 'VIEW') {
                  <span matListItemLine>{{ 'configuration.viewOnly' | transloco }}</span>
                }
              </a>
            }
          </mat-nav-list>
        </nav>
        <router-outlet />
      </app-settings-layout>
    </app-page>
  `,
  host: { '(window:beforeunload)': 'unsavedChanges.warnBeforeUnload($event)' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConfigurationLayout {
  protected readonly sections = inject(ConfigurationSections);
  protected readonly unsavedChanges = inject(UnsavedChanges);
}
