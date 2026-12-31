import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  inject,
  input,
  output,
  viewChild,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslocoPipe } from '@jsverse/transloco';

import { Session } from '../auth/session';
import { ActiveClinic } from '../clinic/active-clinic';
import { PatientSearch } from '../search/patient-search';
import { ClinicMenu } from './clinic-menu';
import { HELP_PANEL_ID } from './help-panel';
import { NAVIGATION, PATIENTS_PATH, visibleNavigation } from './navigation';
import { UserMenu } from './user-menu';

/** The id of the side menu, which the button of the top bar controls. */
export const SIDENAV_ID = 'shell-sidenav';

/**
 * The top bar (DESIGN.md «Maquetación», «Marco»), 48 px high and the page's banner, so nothing of
 * the frame sits outside a landmark. On the left, the button of the menu, the brand and the clinic
 * selector; in the centre, the patient search; on the right, the button of the
 * Help and the user menu.
 *
 * The search is shown to the roles that may open «Pacientes»: the same condition as that entry of
 * the side menu. The backend checks the role of every search anyway.
 */
@Component({
  selector: 'app-topbar',
  imports: [
    ClinicMenu,
    MatButtonModule,
    MatIconModule,
    MatTooltipModule,
    PatientSearch,
    TranslocoPipe,
    UserMenu,
  ],
  templateUrl: './topbar.html',
  styleUrl: './topbar.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Topbar {
  private readonly clinic = inject(ActiveClinic);
  private readonly session = inject(Session);

  /** The side menu is open (a narrow screen) or unfolded (a wide one). */
  readonly menuExpanded = input.required<boolean>();
  readonly menuToggle = output<void>();
  /** The Help is open beside the screen, or over it. */
  readonly helpOpen = input(false);
  readonly helpToggle = output<void>();

  private readonly help = viewChild.required('help', { read: ElementRef<HTMLElement> });
  protected readonly helpPanelId = HELP_PANEL_ID;

  protected readonly sidenavId = SIDENAV_ID;

  protected readonly canSearchPatients = computed(() =>
    visibleNavigation(NAVIGATION, this.clinic.roles(), this.session.isPlatformAdmin()).some(
      (item) => item.path === PATIENTS_PATH,
    ),
  );

  /** The focus goes back to the button once the Help closes. */
  focusHelp(): void {
    this.help().nativeElement.focus();
  }
}
