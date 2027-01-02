import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { CONFIGURATION_ROUTE } from '../../core/auth/routes';
import { ClinicRole } from '../../core/clinic/active-clinic';
import {
  AGENDA_PATH,
  NAVIGATION,
  NavItem,
  PATIENTS_PATH,
  visibleNavigation,
} from '../../core/layout/navigation';
import { FormSection } from '../../shared/layout/form-section';
import { PATIENT_EDITORS } from '../patients/patient-roles';

/** A menu entry, whose roles and icon the shortcut keeps unless it says otherwise. */
function shortcut(path: string, key: string, changes: Partial<NavItem> = {}): NavItem {
  const entry = NAVIGATION.find((item) => item.path === path);
  if (!entry) {
    throw new Error(`No menu entry for ${path}`);
  }
  return { ...entry, labelKey: `home.shortcuts.${key}`, ...changes };
}

const BOOK_PATH = `${AGENDA_PATH}/nueva`;

/** In the order they are shown. Whoever sees the agenda may book in it. */
const SHORTCUTS: readonly NavItem[] = [
  shortcut(AGENDA_PATH, 'book', { path: BOOK_PATH, icon: 'add' }),
  shortcut(AGENDA_PATH, 'agenda'),
  shortcut(PATIENTS_PATH, 'newPatient', {
    path: `${PATIENTS_PATH}/nuevo`,
    icon: 'person',
    clinicRoles: PATIENT_EDITORS,
  }),
  shortcut(PATIENTS_PATH, 'patients'),
  shortcut(CONFIGURATION_ROUTE, 'configuration'),
];

/**
 * What each role does most, on the home page (M00-T29): each one only what the menu and the screens
 * already offer them. Booking goes first and stands out.
 */
@Component({
  selector: 'app-shortcuts',
  imports: [FormSection, MatIconModule, RouterLink, TranslocoPipe],
  template: `
    <app-form-section [title]="'home.shortcuts.title' | transloco">
      <ul class="shortcuts">
        @for (item of visible(); track item.path) {
          <li>
            <a
              class="shortcut"
              [class.shortcut--main]="item.path === bookPath"
              [routerLink]="item.path"
            >
              <mat-icon class="shortcut__icon" [svgIcon]="item.icon" aria-hidden="true" />
              <span>
                <span class="shortcut__title">{{ item.labelKey + '.title' | transloco }}</span>
                <span class="shortcut__text">{{ item.labelKey + '.text' | transloco }}</span>
              </span>
            </a>
          </li>
        }
      </ul>
    </app-form-section>
  `,
  styles: `
    .shortcuts {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(18rem, 100%), 1fr));
      gap: var(--ds-space-4);
      margin: 0;
      padding: 0;
      list-style: none;
    }

    .shortcut {
      display: flex;
      align-items: flex-start;
      gap: var(--ds-space-3);
      box-sizing: border-box;
      block-size: 100%;
      padding: var(--ds-space-4);
      border: var(--ds-border-width) solid var(--ds-color-border-subtle);
      border-radius: var(--ds-radius-md);
      background: var(--ds-color-surface);
      color: var(--ds-color-text);
      text-decoration: none;
    }

    .shortcut:hover {
      background: var(--ds-color-surface-muted);
    }

    .shortcut__icon {
      flex: none;
      color: var(--ds-color-primary);
    }

    .shortcut__title {
      display: block;
      font: var(--ds-font-section-title);
    }

    .shortcut__text {
      display: block;
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body-small);
    }

    // The main action of the page, with the colours of a main button.
    .shortcut--main {
      border-color: var(--ds-color-primary);
      background: var(--ds-color-primary);
      color: var(--ds-color-on-primary);
    }

    .shortcut--main:hover {
      background: var(--ds-color-primary-hover);
    }

    .shortcut--main .shortcut__icon,
    .shortcut--main .shortcut__text {
      color: inherit;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Shortcuts {
  readonly roles = input.required<readonly ClinicRole[]>();

  protected readonly bookPath = BOOK_PATH;
  protected readonly visible = computed(() => visibleNavigation(SHORTCUTS, this.roles(), false));
}
