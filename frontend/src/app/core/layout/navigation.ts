import { CLINIC_ROLES, ClinicRole, hasAnyRole } from '../clinic/active-clinic';

/** The groups of the side menu (DESIGN.md «Maquetación», «Marco»), in the order they are shown. */
export type NavGroupId = 'clinic' | 'management' | 'administration';

export interface NavGroup {
  readonly id: NavGroupId;
  readonly labelKey: string;
}

export const NAV_GROUPS: readonly NavGroup[] = [
  { id: 'clinic', labelKey: 'layout.groups.clinic' },
  { id: 'management', labelKey: 'layout.groups.management' },
  { id: 'administration', labelKey: 'layout.groups.administration' },
];

/**
 * An entry of the side menu and who sees it: the roles in the active clinic, or the platform
 * administration. Hiding an entry is not access control; the backend checks every request.
 */
export interface NavItem {
  readonly path: string;
  readonly labelKey: string;
  readonly icon: string;
  readonly group: NavGroupId;
  /** Active only on this exact path (the home page), not on the pages below it. */
  readonly exact?: boolean;
  readonly clinicRoles?: readonly ClinicRole[];
  readonly platform?: boolean;
}

/** A group with the entries the user sees in it: a group with none is never built. */
export interface VisibleNavGroup extends NavGroup {
  readonly items: readonly NavItem[];
}

/** The patients entry: the top bar shows the patient search to the same roles that see it. */
export const PATIENTS_PATH = '/pacientes';

export const AGENDA_PATH = '/agenda';

/** Who sees the agenda, as the backend decides it (scheduling.internal.Appointments). */
export const AGENDA_ROLES: readonly ClinicRole[] = [
  'ADMIN_CLINICA',
  'ODONTOLOGO',
  'HIGIENISTA',
  'RECEPCION',
];

export const NAVIGATION: readonly NavItem[] = [
  {
    path: '/',
    labelKey: 'layout.nav.home',
    icon: 'home',
    group: 'clinic',
    exact: true,
    clinicRoles: CLINIC_ROLES,
  },
  {
    path: AGENDA_PATH,
    labelKey: 'layout.nav.agenda',
    icon: 'calendar',
    group: 'clinic',
    clinicRoles: AGENDA_ROLES,
  },
  {
    path: PATIENTS_PATH,
    labelKey: 'layout.nav.patients',
    icon: 'patients',
    group: 'clinic',
    clinicRoles: CLINIC_ROLES,
  },
  {
    path: '/configuracion',
    labelKey: 'layout.nav.configuration',
    icon: 'settings',
    group: 'administration',
    clinicRoles: CLINIC_ROLES,
    platform: true,
  },
];

/** The entries the user may use with any of their roles in the active clinic or their realm roles. */
export function visibleNavigation(
  items: readonly NavItem[],
  roles: readonly ClinicRole[],
  platformAdmin: boolean,
): NavItem[] {
  return items.filter(
    (item) =>
      (item.platform === true && platformAdmin) || hasAnyRole(roles, item.clinicRoles ?? []),
  );
}

/** The visible entries by group, in the order of NAV_GROUPS; the groups without any are left out. */
export function visibleNavigationGroups(
  items: readonly NavItem[],
  roles: readonly ClinicRole[],
  platformAdmin: boolean,
): VisibleNavGroup[] {
  const visible = visibleNavigation(items, roles, platformAdmin);
  return NAV_GROUPS.map((group) => ({
    ...group,
    items: visible.filter((item) => item.group === group.id),
  })).filter((group) => group.items.length > 0);
}
