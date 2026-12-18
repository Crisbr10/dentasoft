package app.dentasoft.documents.internal;

import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The key that signs the record of each destruction of a patient (M04-T08, ADR 0039). Required: the application does
 * not start without it, and no profile gives it a default.
 *
 * <p>{@code infra/staging/reaplicar-destrucciones.sh} verifies the signature with the same key before it reapplies a
 * destruction after a restore, so a record nobody signed with it is refused. Like the keys of the fields, it is in no
 * backup: it lives in the password manager. Error messages name the variable, never its value.
 *
 * @param recordKey the HMAC-SHA256 key, 64 hexadecimal digits ({@code DENTASOFT_ERASURE_RECORD_KEY}). Not one of the
 *     field keys
 */
@ConfigurationProperties("dentasoft.erasures")
record ErasureRecordProperties(@Nullable String recordKey) {

    static final String VARIABLE = "DENTASOFT_ERASURE_RECORD_KEY";

    private static final Pattern KEY = Pattern.compile("[0-9a-fA-F]{64}");

    ErasureRecordProperties {
        parse(recordKey);
    }

    /** The key, for {@code HmacSHA256}. */
    SecretKey secret() {
        return parse(recordKey);
    }

    @Override
    public String toString() {
        return "ErasureRecordProperties[recordKey=<hidden>]";
    }

    private static SecretKey parse(@Nullable String recordKey) {
        if (recordKey == null || recordKey.isBlank()) {
            throw new IllegalArgumentException("dentasoft.erasures.record-key is required: set " + VARIABLE
                    + " to 64 hexadecimal digits (openssl rand -hex 32)");
        }
        if (!KEY.matcher(recordKey.strip()).matches()) {
            throw new IllegalArgumentException(VARIABLE + " must be 64 hexadecimal digits");
        }
        return new SecretKeySpec(HexFormat.of().parseHex(recordKey.strip()), "HmacSHA256");
    }
}
