package es.crisbr.dentasoft.shared;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The keys of field encryption (ADR 0026). All three are required: the application does not start without them, and
 * no profile gives them a default.
 *
 * <p>Error messages name the variable and what is wrong with it, never its value.
 *
 * @param fieldKeys the AES-256 keys of {@link FieldCipher}, as {@code version:key} pairs separated by commas ({@code
 *     DENTASOFT_CRYPTO_FIELD_KEYS}): a positive version and a key of 64 hexadecimal digits. Every version that still
 *     has stored values must stay in the list
 * @param activeFieldKey the version new values are encrypted with ({@code DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY})
 * @param blindIndexKey the HMAC-SHA256 key of {@link BlindIndex}, 64 hexadecimal digits ({@code
 *     DENTASOFT_CRYPTO_BLIND_INDEX_KEY}). Changing it means computing every index again
 */
@ConfigurationProperties("dentasoft.crypto")
record CryptoProperties(
        @Nullable String fieldKeys,
        @Nullable Integer activeFieldKey,
        @Nullable String blindIndexKey) {

    private static final String FIELD_KEYS = "DENTASOFT_CRYPTO_FIELD_KEYS";
    private static final String ACTIVE_FIELD_KEY = "DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY";
    private static final String BLIND_INDEX_KEY = "DENTASOFT_CRYPTO_BLIND_INDEX_KEY";

    /** 32 bytes: an AES-256 key, and the block HMAC-SHA256 works best with. */
    private static final Pattern KEY = Pattern.compile("[0-9a-fA-F]{64}");

    private static final Pattern VERSION = Pattern.compile("[1-9][0-9]{0,5}");

    CryptoProperties {
        Map<Integer, SecretKey> keys = parseFieldKeys(fieldKeys);
        if (activeFieldKey == null) {
            throw new IllegalArgumentException("dentasoft.crypto.active-field-key is required: set " + ACTIVE_FIELD_KEY
                    + " to the version new values are encrypted with");
        }
        if (!keys.containsKey(activeFieldKey)) {
            throw new IllegalArgumentException(
                    ACTIVE_FIELD_KEY + " is " + activeFieldKey + ", but " + FIELD_KEYS + " has no key of that version");
        }
        parseBlindIndexKey(blindIndexKey);
    }

    /** The field keys, by version. */
    Map<Integer, SecretKey> fieldKeysByVersion() {
        return parseFieldKeys(fieldKeys);
    }

    /** The version new values are encrypted with. */
    int activeFieldKeyVersion() {
        if (activeFieldKey == null) {
            throw new IllegalStateException("No active field key");
        }
        return activeFieldKey;
    }

    SecretKey blindIndexSecret() {
        return parseBlindIndexKey(blindIndexKey);
    }

    private static Map<Integer, SecretKey> parseFieldKeys(@Nullable String fieldKeys) {
        if (fieldKeys == null || fieldKeys.isBlank()) {
            throw new IllegalArgumentException("dentasoft.crypto.field-keys is required: set " + FIELD_KEYS
                    + " to version:key pairs separated by commas, each key 64 hexadecimal digits");
        }
        Map<Integer, SecretKey> keys = new LinkedHashMap<>();
        String[] entries = fieldKeys.split(",", -1);
        for (int position = 0; position < entries.length; position++) {
            String entry = entries[position].strip();
            int separator = entry.indexOf(':');
            String version = separator < 0 ? "" : entry.substring(0, separator).strip();
            String key = separator < 0 ? "" : entry.substring(separator + 1).strip();
            if (!VERSION.matcher(version).matches() || !KEY.matcher(key).matches()) {
                throw new IllegalArgumentException(FIELD_KEYS + ": entry " + (position + 1)
                        + " must be version:key, with a positive version and a key of 64 hexadecimal digits");
            }
            if (keys.put(Integer.valueOf(version), aesKey(key)) != null) {
                throw new IllegalArgumentException(FIELD_KEYS + ": version " + version + " appears more than once");
            }
        }
        return keys;
    }

    private static SecretKey parseBlindIndexKey(@Nullable String blindIndexKey) {
        if (blindIndexKey == null || blindIndexKey.isBlank()) {
            throw new IllegalArgumentException("dentasoft.crypto.blind-index-key is required: set " + BLIND_INDEX_KEY
                    + " to 64 hexadecimal digits");
        }
        String key = blindIndexKey.strip();
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(BLIND_INDEX_KEY + " must be 64 hexadecimal digits");
        }
        return new SecretKeySpec(HexFormat.of().parseHex(key), BlindIndex.ALGORITHM);
    }

    private static SecretKey aesKey(String hex) {
        return new SecretKeySpec(HexFormat.of().parseHex(hex), "AES");
    }

    @Override
    public String toString() {
        return "CryptoProperties[fieldKeys=***, activeFieldKey=%s, blindIndexKey=***]".formatted(activeFieldKey);
    }
}
