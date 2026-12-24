import { Route, Routes } from '@angular/router';

import { UnsavedChanges, unsavedChangesGuard } from '../../shared/forms/unsaved-changes';
import { firstSectionGuard, sectionGuard } from './configuration-guards';
import { ConfigurationLayout } from './configuration-layout';
import { ConfigurationIndex, NoAccess } from './configuration-pages';
import { SECTIONS, SectionEntry, SectionId } from './configuration-sections';

/** The screen of each section. */
const SCREENS: Record<SectionId, NonNullable<Route['loadComponent']>> = {
  CLINIC: () => import('../clinic/clinic-home').then((m) => m.ClinicHome),
  USERS_AND_ROLES: () => import('../clinic-users/clinic-users-home').then((m) => m.ClinicUsersHome),
  PRACTITIONERS: () =>
    import('../practitioners/practitioners-home').then((m) => m.PractitionersHome),
  AGENDA: () => import('../agenda-settings/agenda-settings-home').then((m) => m.AgendaSettingsHome),
  PRIVACY_AND_GDPR: () => import('../privacy/privacy-home').then((m) => m.PrivacyHome),
  SECURITY_AND_AUDIT: () => import('../audit-log/audit-log-home').then((m) => m.AuditLogHome),
  PREFERENCES: () => import('../preferences/preferences-home').then((m) => m.PreferencesHome),
  PLATFORM: () => import('../platform/platform-home').then((m) => m.PlatformHome),
};

function sectionRoute(section: SectionEntry): Route {
  return {
    path: section.path,
    canActivate: [sectionGuard],
    canDeactivate: [unsavedChangesGuard],
    data: { section: section.id, labelKey: section.labelKey },
    loadComponent: SCREENS[section.id],
  };
}

/**
 * /configuracion (M02-T09). Guards are only a convenience; see configuration-guards.ts. One record
 * of unsaved changes serves the whole area, so leaving any section with changes asks first.
 */
export const CONFIGURATION_ROUTES: Routes = [
  {
    path: '',
    component: ConfigurationLayout,
    providers: [UnsavedChanges],
    children: [
      {
        path: '',
        pathMatch: 'full',
        canActivate: [firstSectionGuard],
        component: ConfigurationIndex,
      },
      { path: 'sin-acceso', component: NoAccess },
      ...SECTIONS.map(sectionRoute),
    ],
  },
];
