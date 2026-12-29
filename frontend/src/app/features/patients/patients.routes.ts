import { Routes } from '@angular/router';

import { roleGuard } from '../../core/auth/guards';
import { UnsavedChanges, unsavedChangesGuard } from '../../shared/forms/unsaved-changes';
import { PATIENT_EDITORS } from './patient-roles';

/**
 * «Pacientes» (M04-T06). The URL carries the patient's id and nothing else: never a name, a
 * document or a search term (they are personal data, and URLs end up in histories and logs).
 *
 * Leaving the form of a new patient or a record with unsaved changes asks first (#296), also when
 * only the patient of the address changes: the router runs the guard before the record hears of it.
 */
export const PATIENTS_ROUTES: Routes = [
  {
    path: '',
    providers: [UnsavedChanges],
    children: [
      {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('./patients-list').then((m) => m.PatientsList),
      },
      {
        path: 'nuevo',
        canActivate: [roleGuard],
        canDeactivate: [unsavedChangesGuard],
        data: { roles: PATIENT_EDITORS },
        loadComponent: () => import('./patient-create').then((m) => m.PatientCreate),
      },
      {
        path: ':id',
        canDeactivate: [unsavedChangesGuard],
        loadComponent: () => import('./patient-record').then((m) => m.PatientRecord),
      },
    ],
  },
];
