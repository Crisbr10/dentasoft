package es.crisbr.dentasoft.documents.persistence;

import es.crisbr.dentasoft.shared.FieldCipher;
import es.crisbr.dentasoft.tenancy.EncryptedStringConverter;

/**
 * The encrypted columns of the documents module (V025, ADR 0026), one converter each: a value encrypted for one of
 * them is not decrypted in another.
 */
final class EncryptedColumns {

    private EncryptedColumns() {}

    static final class DocumentOriginalName extends EncryptedStringConverter {
        DocumentOriginalName(FieldCipher cipher) {
            super(cipher, "document.original_name");
        }
    }
}
