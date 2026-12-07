import { Routes } from '@angular/router';

import { roleGuard } from '../../core/auth/guards';
import { PATIENT_EDITORS } from './patient-roles';

/**
 * «Pacientes» (M04-T06). The URL carries the patient's id and nothing else: never a name, a
 * document or a search term (they are personal data, and URLs end up in histories and logs).
 */
export const PATIENTS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () => import('./patients-list').then((m) => m.PatientsList),
  },
  {
    path: 'nuevo',
    canActivate: [roleGuard],
    data: { roles: PATIENT_EDITORS },
    loadComponent: () => import('./patient-create').then((m) => m.PatientCreate),
  },
  {
    path: ':id',
    loadComponent: () => import('./patient-record').then((m) => m.PatientRecord),
  },
];
