package es.crisbr.dentasoft.shared;

import org.jspecify.annotations.Nullable;

/**
 * A stored value could not be decrypted: it is not an encrypted value, its key is missing, or it was encrypted for
 * another clinic or column, or changed afterwards.
 *
 * <p>The message names the column and the reason only. It never repeats the stored value, which could be a value left
 * in clear by mistake.
 */
public class FieldDecryptionException extends RuntimeException {

    FieldDecryptionException(String column, String reason, @Nullable Throwable cause) {
        super("Cannot decrypt " + column + ": " + reason, cause);
    }
}
