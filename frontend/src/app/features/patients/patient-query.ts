import { PatientSearchRequest } from '../../api/models/patient-search-request';
import { isSpanishTaxId, normalizeTaxId } from '../../shared/forms/tax-id';

/** The criteria a typed text becomes: at most one of them. */
export type PatientQueryCriteria = Pick<
  PatientSearchRequest,
  'name' | 'nationalId' | 'phone' | 'recordNumber'
>;

/** The criteria of the backend a typed text can become, as PatientSearchRequest names them. */
export const PATIENT_QUERY_CRITERIA: readonly (keyof PatientQueryCriteria)[] = [
  'name',
  'nationalId',
  'phone',
  'recordNumber',
];

/** The longest name the backend searches by (PatientSearchRequest.name). */
export const PATIENT_QUERY_MAX_LENGTH = 100;

// A DNI (8 digits and a letter) or a NIE (X, Y or Z, 7 digits and a letter), already normalized.
// A CIF is a company's, never a patient's.
const PERSONAL_ID = /^(?:[0-9]{8}|[XYZ][0-9]{7})[A-Z]$/;
// What a telephone is written with besides its digits.
const PHONE_SEPARATORS = /[\s.\-()]/g;
// Spanish numbers start with 6 or 7 (mobile) or 8 or 9 (landline); the prefix counts only with
// + or 00 in front, as for the backend (PatientSearchRequest.phone).
const SPANISH_PHONE = /^(?:\+34|0034)?[6-9][0-9]{8}$/;
const DIGITS = /^[0-9]+$/;

/**
 * What the only field of «Pacientes» (M00-T17) searches by, guessed from what is typed, so the
 * backend gets the criterion it already has:
 *
 * - a DNI or NIE with the right letter is the document (`12345678Z`, `x-1234567-l`);
 * - a Spanish telephone, nine digits from 6 to 9 with or without +34 or 0034, is the telephone
 *   (`612 345 678`, `+34 612345678`);
 * - any other number is the record number, which is a positive integer (`42`, `007`, `12345678`);
 * - the rest is the name (`Ana`, `García 12`, a document with a wrong letter).
 *
 * Nine digits from 6 to 9 could be a record number too; a clinic would need hundreds of millions
 * of patients to reach one, so they are a telephone. A number no record can have (0, or one too
 * big for JavaScript) is searched as a name, which finds nobody instead of failing.
 */
export function classifyPatientQuery(text: string): PatientQueryCriteria {
  const typed = text.trim();
  if (typed === '') {
    return {};
  }
  const document = normalizeTaxId(typed);
  if (PERSONAL_ID.test(document) && isSpanishTaxId(document)) {
    return { nationalId: document };
  }
  const phone = typed.replace(PHONE_SEPARATORS, '');
  if (SPANISH_PHONE.test(phone)) {
    return { phone };
  }
  if (DIGITS.test(typed)) {
    const recordNumber = Number(typed);
    if (recordNumber > 0 && Number.isSafeInteger(recordNumber)) {
      return { recordNumber };
    }
  }
  return { name: typed };
}
