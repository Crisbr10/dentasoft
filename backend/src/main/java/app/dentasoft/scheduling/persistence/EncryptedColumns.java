package app.dentasoft.scheduling.persistence;

import app.dentasoft.shared.FieldCipher;
import app.dentasoft.tenancy.EncryptedStringConverter;

/**
 * The encrypted columns of the scheduling module (V027 and V028, ADR 0026), one converter each: a value encrypted for one of
 * them is not decrypted in another.
 */
final class EncryptedColumns {

    private EncryptedColumns() {}

    static final class AppointmentReason extends EncryptedStringConverter {
        AppointmentReason(FieldCipher cipher) {
            super(cipher, "appointment.reason");
        }
    }

    static final class AppointmentNotes extends EncryptedStringConverter {
        AppointmentNotes(FieldCipher cipher) {
            super(cipher, "appointment.notes");
        }
    }

    static final class AppointmentSpecialCaseReason extends EncryptedStringConverter {
        AppointmentSpecialCaseReason(FieldCipher cipher) {
            super(cipher, "appointment.special_case_reason");
        }
    }
}
