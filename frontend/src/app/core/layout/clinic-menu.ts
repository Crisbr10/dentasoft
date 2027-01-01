import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { Router, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { CLINIC_SELECTOR_ROUTE } from '../auth/routes';
import { ActiveClinic } from '../clinic/active-clinic';
import { PageExit } from '../leaving/page-exit';

/**
 * The clinic selector of the top bar (DESIGN.md «Maquetación», «Marco»): a button with the name of
 * the active clinic. With several clinics that can be chosen it opens a menu to work in another one; with a single
 * one it leads to /clinica, where invitations are accepted too. A user with no clinic and no
 * invitation (a platform administrator) has nothing to choose, so it shows nothing.
 *
 * The icon goes straight inside each button: mat-button only sets apart an icon it receives
 * directly, and one from an ng-template lands in the text and pushes it down (#329).
 *
 * It never decides which clinic is valid: ActiveClinic.select only takes one of the user's own
 * clinics, and the backend checks X-Clinic-Id against the membership on every request.
 */
@Component({
  selector: 'app-clinic-menu',
  imports: [MatButtonModule, MatIconModule, MatMenuModule, RouterLink, TranslocoPipe],
  template: `
    @let label = name() ?? ('layout.clinic.choose' | transloco);
    @if (visible()) {
      @if (several()) {
        <button
          mat-button
          type="button"
          class="clinic-menu__button"
          [matMenuTriggerFor]="menu"
          [attr.aria-label]="name() ? ('layout.clinic.switch' | transloco: { name: name() }) : null"
        >
          <mat-icon svgIcon="business" />
          <span class="clinic-menu__name">{{ label }}</span>
        </button>
        <mat-menu #menu="matMenu" [aria-label]="'layout.clinic.menu' | transloco">
          @for (option of clinic.selectable(); track option.clinicId) {
            <button
              mat-menu-item
              type="button"
              role="menuitemradio"
              [attr.aria-checked]="option.clinicId === clinic.id()"
              (click)="choose(option.clinicId)"
            >
              <mat-icon
                svgIcon="check-circle"
                [class.clinic-menu__check--off]="option.clinicId !== clinic.id()"
              />
              <span>{{ option.name }}</span>
            </button>
          }
          <a mat-menu-item [routerLink]="selectorRoute">
            <mat-icon svgIcon="swap" />
            <span>{{ 'layout.clinic.list' | transloco }}</span>
          </a>
        </mat-menu>
      } @else {
        <button
          mat-button
          type="button"
          class="clinic-menu__button"
          [attr.aria-label]="name() ? ('layout.clinic.open' | transloco: { name: name() }) : null"
          (click)="openClinics()"
        >
          <mat-icon svgIcon="business" />
          <span class="clinic-menu__name">{{ label }}</span>
        </button>
      }
    }
  `,
  styles: `
    .clinic-menu__check--off {
      visibility: hidden;
    }

    .clinic-menu__name {
      display: inline-block;
      /* Whole from 1000px of bar, and down to 8rem as the bar narrows, so the search keeps its room. */
      max-inline-size: clamp(8rem, 41.6cqi - 12rem, 14rem);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      vertical-align: middle;
    }

    /* On a narrow bar only the icon is left: the name goes on in the aria-label, and pressing the
       button shows it. */
    @container topbar (inline-size < 40rem) {
      .clinic-menu__button {
        min-inline-size: var(--topbar-button-size);
      }

      .clinic-menu__name {
        display: none;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ClinicMenu {
  protected readonly clinic = inject(ActiveClinic);
  private readonly router = inject(Router);
  private readonly exit = inject(PageExit);
  protected readonly selectorRoute = CLINIC_SELECTOR_ROUTE;

  protected readonly visible = computed(
    () => this.clinic.clinics().length > 0 || this.clinic.invitations().length > 0,
  );
  /** More than one clinic to work in: a suspended clinic cannot be chosen, so it does not count. */
  protected readonly several = computed(() => this.clinic.selectable().length > 1);
  protected readonly name = computed(() => this.clinic.current()?.name ?? null);

  /**
   * Works in another clinic, starting again from the home page so no page keeps the old data. The
   * page is drawn again before the router can ask about unsaved changes, so this asks first.
   */
  protected async choose(clinicId: string | undefined): Promise<void> {
    if (!clinicId || clinicId === this.clinic.id() || !(await this.exit.mayLeave())) {
      return;
    }
    if (this.clinic.select(clinicId)) {
      await this.router.navigateByUrl('/');
    }
  }

  protected async openClinics(): Promise<void> {
    await this.router.navigateByUrl(CLINIC_SELECTOR_ROUTE);
  }
}
