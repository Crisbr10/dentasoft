import { HttpErrorResponse } from '@angular/common/http';

import { Api } from '../../api/api';
import { ownAgendaColor } from '../../api/fn/practitioner-roles-controller/own-agenda-color';
import { ClinicRole, hasAnyRole } from '../../core/clinic/active-clinic';
import { CLINICAL_ROLES } from './schedule-rules';

/** The user's own practitioner record: the backend finds it by their user, and answers 404 if none. */
export async function ownPractitionerId(
  api: Api,
  roles: readonly ClinicRole[],
): Promise<string | null> {
  if (!hasAnyRole(roles, CLINICAL_ROLES)) {
    return null;
  }
  try {
    return (await api.invoke(ownAgendaColor)).practitionerId ?? null;
  } catch (error) {
    if (error instanceof HttpErrorResponse && error.status === 404) {
      return null;
    }
    throw error;
  }
}
