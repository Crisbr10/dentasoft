import { Routes } from '@angular/router';

import { roleGuard } from '../../core/auth/guards';
import { AGENDA_ROLES } from '../../core/layout/navigation';

/** «Agenda» (M06-T05). The URL carries nothing: neither the patients nor the day being looked at. */
export const AGENDA_ROUTES: Routes = [
  {
    path: '',
    canActivate: [roleGuard],
    data: { roles: AGENDA_ROLES },
    loadComponent: () => import('./agenda').then((m) => m.Agenda),
  },
];
