import { ConsentTextDetails } from '../../api/models/consent-text-details';

/** A consent purpose: the closed list of the backend's ContactPurpose (ADR 0028). */
export type ConsentPurpose = NonNullable<ConsentTextDetails['purpose']>;

/** Every purpose, in the backend's order. */
export const CONSENT_PURPOSES: readonly ConsentPurpose[] = [
  'APPOINTMENT_REMINDERS',
  'SERVICE_NOTICES',
  'MARKETING',
];
