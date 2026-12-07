import { Routes } from '@angular/router';

/**
 * «Pacientes» (M04-T06). The URL carries the patient's id and nothing else: never a name, a
 * document or a search term (they are personal data, and URLs end up in histories and logs).
 */
export const PATIENTS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () => import('./patients-list').then((m) => m.PatientsList),
  },
];
