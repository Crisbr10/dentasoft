import { LegalHoldRequest } from '../../api/models/legal-hold-request';

/** Why a patient is held (and why a blocked patient's data is exported): the backend's closed list. */
export type LegalHoldReason = LegalHoldRequest['reason'];

export const LEGAL_HOLD_REASONS: readonly LegalHoldReason[] = [
  'CLAIM',
  'JUDICIAL_PROCEEDING',
  'AUTHORITY_REQUEST',
];

/** `prefix + reason` is the reason's label in es.json. */
export const LEGAL_HOLD_REASON_KEY = 'patients.legalHolds.reasons.';

/** The longest note of a hold, as the backend's LegalHoldRequest. */
export const LEGAL_HOLD_NOTE_MAX = 2000;
