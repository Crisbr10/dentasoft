import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import {
  ChangeDetectionStrategy,
  Component,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIconModule } from '@angular/material/icon';
import { MatSidenav, MatSidenavContainer, MatSidenavModule } from '@angular/material/sidenav';
import { MatTooltipModule } from '@angular/material/tooltip';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { map } from 'rxjs';

import { Session } from '../auth/session';
import { ActiveClinic } from '../clinic/active-clinic';
import { LostSaves } from './lost-saves';
import { NAVIGATION, visibleNavigationGroups } from './navigation';
import { SidebarState } from './sidebar-state';
import { SIDENAV_ID, Topbar } from './topbar';

/**
 * The frame of the application (DESIGN.md «Maquetación», «Marco»): the top bar, the side menu with
 * its groups according to the user's roles, which folds into a bar of icons, and the content area.
 * On a narrow screen the side menu is hidden and opens over the content. The content is created
 * again when the active clinic changes, so no page keeps the data of the previous clinic.
 */
@Component({
  selector: 'app-shell',
  imports: [
    LostSaves,
    MatIconModule,
    MatSidenavModule,
    MatTooltipModule,
    RouterLink,
    RouterLinkActive,
    RouterOutlet,
    Topbar,
    TranslocoPipe,
  ],
  templateUrl: './shell.html',
  styleUrl: './shell.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Shell {
  protected readonly clinic = inject(ActiveClinic);
  protected readonly session = inject(Session);
  private readonly sidebar = inject(SidebarState);
  private readonly injector = inject(Injector);
  private readonly container = viewChild.required(MatSidenavContainer);
  protected readonly sidenavId = SIDENAV_ID;

  protected readonly groups = computed(() =>
    visibleNavigationGroups(NAVIGATION, this.clinic.roles(), this.session.isPlatformAdmin()),
  );

  /** One key per clinic: @for creates the outlet again when it changes. */
  protected readonly contentKey = computed(() => [this.clinic.id() ?? 'none']);

  protected readonly isHandset = toSignal(
    inject(BreakpointObserver)
      .observe(Breakpoints.Handset)
      .pipe(map((state) => state.matches)),
    { initialValue: false },
  );

  /** The bar of icons is for wide screens: a narrow one opens the whole menu over the content. */
  protected readonly rail = computed(() => this.sidebar.collapsed() && !this.isHandset());

  constructor() {
    // The container measures the side menu to leave room for it: measure again once its width has
    // changed on the screen.
    effect(() => {
      this.rail();
      afterNextRender(() => this.container().updateContentMargins(), { injector: this.injector });
    });
  }

  /** On a narrow screen the menu opens and closes; on a wide one it folds and unfolds. */
  protected toggleMenu(sidenav: MatSidenav): void {
    if (this.isHandset()) {
      void sidenav.toggle();
    } else {
      this.sidebar.toggle();
    }
  }

  /** On phones the menu covers the content, so close it after choosing an option. */
  protected closeOnHandset(sidenav: MatSidenav): void {
    if (this.isHandset()) {
      void sidenav.close();
    }
  }
}
