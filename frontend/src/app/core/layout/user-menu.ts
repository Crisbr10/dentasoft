import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { CONFIGURATION_ROUTE } from '../auth/routes';
import { Session } from '../auth/session';
import { CLINIC_ROLES, ActiveClinic, hasAnyRole } from '../clinic/active-clinic';
import { PageExit } from '../leaving/page-exit';

/** The user's own preferences, a section of the configuration area (M02-T10). */
export const PREFERENCES_ROUTE = `${CONFIGURATION_ROUTE}/preferencias`;

/**
 * The user menu of the top bar (DESIGN.md «Maquetación», «Marco»): the user's name on the button,
 * and in the menu their preferences and the way out. The preferences belong to a clinic, so a
 * user without an active clinic (a platform administrator) does not see them; hiding the entry is
 * not access control, the section guard and the backend decide.
 */
@Component({
  selector: 'app-user-menu',
  imports: [MatButtonModule, MatIconModule, MatMenuModule, RouterLink, TranslocoPipe],
  template: `
    @let name = session.userName() ?? ('layout.user.account' | transloco);
    <button
      mat-button
      type="button"
      class="user-menu__button"
      [matMenuTriggerFor]="menu"
      [attr.aria-label]="'layout.user.menu' | transloco: { name }"
    >
      <mat-icon svgIcon="person" />
      <span class="user-menu__name">{{ name }}</span>
    </button>
    <mat-menu #menu="matMenu">
      @if (canSeePreferences()) {
        <a mat-menu-item [routerLink]="preferencesRoute">
          <mat-icon svgIcon="tune" />
          <span>{{ 'layout.user.preferences' | transloco }}</span>
        </a>
      }
      <button mat-menu-item type="button" (click)="logout()">
        <mat-icon svgIcon="logout" />
        <span>{{ 'layout.logout' | transloco }}</span>
      </button>
    </mat-menu>
  `,
  styles: `
    /* The drawing fills the icon: as inline content it would leave room for a line of text below. */
    .user-menu__button > .mat-icon {
      display: flex;
    }

    .user-menu__name {
      display: inline-block;
      max-inline-size: 12rem;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      vertical-align: middle;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class UserMenu {
  protected readonly session = inject(Session);
  private readonly clinic = inject(ActiveClinic);
  private readonly exit = inject(PageExit);
  protected readonly preferencesRoute = PREFERENCES_ROUTE;

  protected readonly canSeePreferences = computed(() =>
    hasAnyRole(this.clinic.roles(), CLINIC_ROLES),
  );

  protected async logout(): Promise<void> {
    if (await this.exit.mayLeave({ loggingOut: true })) {
      this.session.logout();
    }
  }
}
