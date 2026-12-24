import { AgendaBlock } from '../../api/models/agenda-block';
import { ClinicRole, hasAnyRole } from '../../core/clinic/active-clinic';
import { CLINICAL_ROLES } from './schedule-rules';

export type BlockScope = NonNullable<AgendaBlock['scope']>;
export type BlockReason = NonNullable<AgendaBlock['reason']>;

export const BLOCK_SCOPES: readonly BlockScope[] = ['CLINIC', 'PRACTITIONER', 'ROOM'];
export const BLOCK_REASONS: readonly BlockReason[] = ['HOLIDAY', 'VACATION', 'TRAINING', 'OTHER'];

/**
 * Who manages every block, holidays included, as the backend decides it (`AgendaAccess`, ADR
 * 0040). A dentist or hygienist only manages their own. Only for what the screen shows.
 */
export function managesAllBlocks(roles: readonly ClinicRole[]): boolean {
  return hasAnyRole(roles, ['ADMIN_CLINICA', 'RECEPCION']);
}

export function managesBlock(
  roles: readonly ClinicRole[],
  ownId: string | null,
  block: AgendaBlock,
): boolean {
  return (
    managesAllBlocks(roles) ||
    (hasAnyRole(roles, CLINICAL_ROLES) &&
      ownId !== null &&
      block.scope === 'PRACTITIONER' &&
      block.practitionerRoleId === ownId)
  );
}
