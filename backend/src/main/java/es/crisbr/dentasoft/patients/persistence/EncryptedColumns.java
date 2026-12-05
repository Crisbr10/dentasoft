package es.crisbr.dentasoft.patients.persistence;

import es.crisbr.dentasoft.shared.FieldCipher;
import es.crisbr.dentasoft.tenancy.EncryptedStringConverter;

/**
 * The encrypted columns of the patients module (V016, ADR 0026), one converter each: a value encrypted for one of them
 * is not decrypted in another.
 */
final class EncryptedColumns {

    private EncryptedColumns() {}

    static final class PatientNationalId extends EncryptedStringConverter {
        PatientNationalId(FieldCipher cipher) {
            super(cipher, "patient.national_id");
        }
    }

    static final class MedicalHistoryConditions extends EncryptedStringConverter {
        MedicalHistoryConditions(FieldCipher cipher) {
            super(cipher, "medical_history.conditions");
        }
    }

    static final class MedicalHistoryMedications extends EncryptedStringConverter {
        MedicalHistoryMedications(FieldCipher cipher) {
            super(cipher, "medical_history.medications");
        }
    }

    static final class MedicalHistoryNotes extends EncryptedStringConverter {
        MedicalHistoryNotes(FieldCipher cipher) {
            super(cipher, "medical_history.notes");
        }
    }

    static final class AllergySubstance extends EncryptedStringConverter {
        AllergySubstance(FieldCipher cipher) {
            super(cipher, "allergy.substance");
        }
    }

    static final class AllergyNotes extends EncryptedStringConverter {
        AllergyNotes(FieldCipher cipher) {
            super(cipher, "allergy.notes");
        }
    }
}
