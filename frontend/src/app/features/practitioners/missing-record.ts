import { Api } from '../../api/api';
import { list3 } from '../../api/fn/clinic-users-controller/list-3';
import { list1 } from '../../api/fn/practitioner-roles-controller/list-1';
import { ClinicRole, hasAnyRole } from '../../core/clinic/active-clinic';
import { allPages } from '../../shared/lists/all-pages';

/** Only members with these roles may have a practitioner record (`requireEligible`). */
export const CLINICAL_ROLES: readonly ClinicRole[] = ['ODONTOLOGO', 'HIGIENISTA'];

/** In the address of «Profesionales», the user whose record is to be created (never their email). */
export const USER_PARAM = 'usuario';

/** Somebody who treats patients and has no practitioner record. */
export interface MissingRecord {
  /** Null if the clinic's users do not say who it is: the record is created without choosing them. */
  readonly userId: string | null;
}

/**
 * Whether the person just invited with `roles` still needs a practitioner record to have an agenda
 * (M00-T28). Null if they do not, which includes those who got their access back and have one,
 * active or not. If it cannot be read, nobody is told that a record is missing.
 */
export async function missingRecord(
  api: Api,
  email: string,
  roles: readonly ClinicRole[],
): Promise<MissingRecord | null> {
  if (!hasAnyRole(roles, CLINICAL_ROLES)) {
    return null;
  }
  try {
    const [users, active, inactive] = await Promise.all([
      allPages((pageable) => api.invoke(list3, { pageable })),
      allPages((pageable) => api.invoke(list1, { status: 'ACTIVE', pageable })),
      allPages((pageable) => api.invoke(list1, { status: 'INACTIVE', pageable })),
    ]);
    const wanted = email.trim().toLowerCase();
    const user = users.find(({ profile }) => profile?.email?.toLowerCase() === wanted);
    const userId = user?.userId ?? null;
    const linked = [...active, ...inactive].some((record) => record.userId === userId);
    return userId !== null && linked ? null : { userId };
  } catch {
    return null;
  }
}
