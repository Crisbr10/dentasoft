import { Routes } from '@angular/router';

import { roleGuard } from '../../core/auth/guards';
import { AGENDA_ROLES } from '../../core/layout/navigation';

/**
 * «Agenda» (M06-T05). The URL carries neither the patients nor the day being looked at. A link may
 * say the day it opens on (`?dia=`, M06-T07), which leaves the address once it is open.
 */
export const AGENDA_ROUTES: Routes = [
  {
    path: '',
    canActivate: [roleGuard],
    data: { roles: AGENDA_ROLES },
    loadComponent: () => import('./agenda').then((m) => m.Agenda),
  },
  {
    path: 'nueva',
    canActivate: [roleGuard],
    data: { roles: AGENDA_ROLES },
    loadComponent: () => import('./appointment-create').then((m) => m.AppointmentCreate),
  },
];
