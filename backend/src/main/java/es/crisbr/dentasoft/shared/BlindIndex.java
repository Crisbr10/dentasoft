package es.crisbr.dentasoft.shared;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

/**
 * The index of an encrypted column that has to be searched by exact value (ADR 0026): an HMAC-SHA256 of the value,
 * with a key of its own, stored next to the encrypted value. The same value always gives the same index, so a lookup is
 * an equality on an indexed column and decrypts nothing; without the key, the index says nothing about the value.
 *
 * <p>The clinic and the column ({@link EncryptionContext}) are part of what is hashed: the same value in two clinics,
 * or in two columns, has different indexes, so rows cannot be matched across them.
 *
 * <p>Callers normalize the value first (case, spaces), or two spellings of it would not match.
 */
@Component
public final class BlindIndex {

    static final String ALGORITHM = "HmacSHA256";

    /** Never part of a column, a UUID or a value read from a form. */
    private static final byte SEPARATOR = 0;

    private final SecretKey key;

    BlindIndex(CryptoProperties properties) {
        this.key = properties.blindIndexSecret();
    }

    /** The index of {@code value} in {@code context}'s clinic and column: 64 hexadecimal digits. */
    public String of(String value, EncryptionContext context) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update(context.column().getBytes(StandardCharsets.UTF_8));
            mac.update(SEPARATOR);
            mac.update(context.clinicId().toString().getBytes(StandardCharsets.UTF_8));
            mac.update(SEPARATOR);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot compute the index of " + context.column(), e);
        }
    }
}
