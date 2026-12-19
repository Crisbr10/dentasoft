package app.dentasoft.patients.persistence;

import app.dentasoft.shared.FieldCipher;
import app.dentasoft.tenancy.EncryptedStringConverter;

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

    static final class MedicalHistoryVersionConditions extends EncryptedStringConverter {
        MedicalHistoryVersionConditions(FieldCipher cipher) {
            super(cipher, "medical_history_version.conditions");
        }
    }

    static final class MedicalHistoryVersionMedications extends EncryptedStringConverter {
        MedicalHistoryVersionMedications(FieldCipher cipher) {
            super(cipher, "medical_history_version.medications");
        }
    }

    static final class MedicalHistoryVersionNotes extends EncryptedStringConverter {
        MedicalHistoryVersionNotes(FieldCipher cipher) {
            super(cipher, "medical_history_version.notes");
        }
    }

    static final class PatientLegalHoldNote extends EncryptedStringConverter {
        PatientLegalHoldNote(FieldCipher cipher) {
            super(cipher, "patient_legal_hold.note");
        }
    }

    static final class AllergyVersionSubstance extends EncryptedStringConverter {
        AllergyVersionSubstance(FieldCipher cipher) {
            super(cipher, "allergy_version.substance");
        }
    }

    static final class AllergyVersionNotes extends EncryptedStringConverter {
        AllergyVersionNotes(FieldCipher cipher) {
            super(cipher, "allergy_version.notes");
        }
    }
}
