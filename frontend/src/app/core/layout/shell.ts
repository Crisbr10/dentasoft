import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import {
  ChangeDetectionStrategy,
  Component,
  Injector,
  Signal,
  afterNextRender,
  computed,
  effect,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIconModule } from '@angular/material/icon';
import { MatSidenav, MatSidenavContainer, MatSidenavModule } from '@angular/material/sidenav';
import { MatTooltipModule } from '@angular/material/tooltip';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { filter, map } from 'rxjs';

import { Session } from '../auth/session';
import { ActiveClinic } from '../clinic/active-clinic';
import { currentScreen } from './current-screen';
import { HelpPanel } from './help-panel';
import { LostSaves } from './lost-saves';
import { NAVIGATION, visibleNavigationGroups } from './navigation';
import { SidebarState } from './sidebar-state';
import { SIDENAV_ID, Topbar } from './topbar';

/** With this much window the Help goes beside the screen; with less, over it (DESIGN.md «Marco»). */
const HELP_FITS = '(min-width: 1024px)';
/** With this much, beside the screen and the unfolded menu. */
const HELP_AND_MENU_FIT = '(min-width: 1280px)';

/**
 * The frame of the application (DESIGN.md «Maquetación», «Marco»): the top bar, the side menu with
 * its groups according to the user's roles, which folds into a bar of icons, and the content area.
 * On a narrow screen the side menu is hidden and opens over the content. The content is created
 * again when the active clinic changes, so no page keeps the data of the previous clinic.
 *
 * The Help opens on the right, beside the content or over it. Neither opening it nor changing from
 * one to the other touches the content, so nothing written there is lost.
 */
@Component({
  selector: 'app-shell',
  imports: [
    HelpPanel,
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
  private readonly breakpoints = inject(BreakpointObserver);
  private readonly container = viewChild.required(MatSidenavContainer);
  protected readonly sidenavId = SIDENAV_ID;

  protected readonly groups = computed(() =>
    visibleNavigationGroups(NAVIGATION, this.clinic.roles(), this.session.isPlatformAdmin()),
  );

  /** One key per clinic: @for creates the outlet again when it changes. */
  protected readonly contentKey = computed(() => [this.clinic.id() ?? 'none']);

  protected readonly isHandset = this.matches(Breakpoints.Handset);

  protected readonly helpOpen = signal(false);
  protected readonly helpFits = this.matches(HELP_FITS);
  private readonly helpAndMenuFit = this.matches(HELP_AND_MENU_FIT);
  /** The Help is beside the screen and takes the room of the menu. */
  private readonly squeezed = computed(
    () => this.helpOpen() && this.helpFits() && !this.helpAndMenuFit(),
  );
  /** Folded while it is squeezed, unless they unfold it: the choice they made is not touched. */
  private readonly squeezedRail = linkedSignal(() => this.squeezed());

  /** The bar of icons is for wide screens: a narrow one opens the whole menu over the content. */
  protected readonly rail = computed(
    () => !this.isHandset() && (this.squeezed() ? this.squeezedRail() : this.sidebar.collapsed()),
  );

  private readonly router = inject(Router);
  protected readonly screen = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => currentScreen(this.router)),
    ),
    { initialValue: currentScreen(this.router) },
  );

  constructor() {
    // The container measures the side menu to leave room for it: measure again once its width has
    // changed on the screen.
    effect(() => {
      this.rail();
      afterNextRender(() => this.container().updateContentMargins(), { injector: this.injector });
    });
  }

  private matches(query: string | string[]): Signal<boolean> {
    return toSignal(this.breakpoints.observe(query).pipe(map((state) => state.matches)), {
      initialValue: false,
    });
  }

  /** On a narrow screen the menu opens and closes; on a wide one it folds and unfolds. */
  protected toggleMenu(sidenav: MatSidenav): void {
    if (this.isHandset()) {
      void sidenav.toggle();
    } else if (this.squeezed()) {
      this.squeezedRail.update((folded) => !folded);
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
