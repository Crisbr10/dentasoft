import { ClinicRole } from '../../core/clinic/active-clinic';

// Who may do what with patients, as the backend decides it (patients.internal.Patients,
// ClinicalRecords, Consents). The screens only hide what a role cannot use; the backend checks
// every request.

/** Create and edit patients: every role but FACTURACION. */
export const PATIENT_EDITORS: readonly ClinicRole[] = [
  'ADMIN_CLINICA',
  'ODONTOLOGO',
  'HIGIENISTA',
  'RECEPCION',
];

/** Deactivate a patient. */
export const PATIENT_DEACTIVATORS: readonly ClinicRole[] = ['ADMIN_CLINICA', 'RECEPCION'];

/** Reactivate a patient, and see deactivated ones in the search. */
export const PATIENT_ADMINS: readonly ClinicRole[] = ['ADMIN_CLINICA'];

/** Read and change the medical history and the allergies. ADMIN_CLINICA alone cannot. */
export const CLINICAL_ROLES: readonly ClinicRole[] = ['ODONTOLOGO', 'HIGIENISTA'];

/** Record a consent: every role but FACTURACION (any role may record a revocation). */
export const CONSENT_GRANTERS: readonly ClinicRole[] = PATIENT_EDITORS;
