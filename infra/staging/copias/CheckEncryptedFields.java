import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks, in the restore drill ({@code infra/staging/restaurar.sh}, ADR 0026), that values of the encrypted columns of
 * a restored copy decrypt with the keys from the password manager, which are in no copy.
 *
 * <p>Everything comes on the standard input, one item per line:
 *
 * <pre>
 * field-keys=&lt;DENTASOFT_CRYPTO_FIELD_KEYS&gt;
 * blind-index-key=&lt;DENTASOFT_CRYPTO_BLIND_INDEX_KEY&gt;
 * &lt;clinic id&gt;|&lt;table.column&gt;|&lt;stored value&gt;|&lt;its blind index, or nothing&gt;
 * </pre>
 *
 * <p>It prints which columns pass, and never a key, a stored value nor a decrypted one. Exit status: 0 when every value
 * decrypts (and every blind index matches), 3 when one does not, 2 when the input is not valid. Any other status (1 is
 * what the JVM returns when it cannot compile or run this file) means the check itself failed, not the keys.
 *
 * <p>The format is the one of {@code es.crisbr.dentasoft.shared.FieldCipher} and {@code BlindIndex}, written again
 * here so the drill needs nothing but a JDK: {@code RestoreDrillCheckTests} in the backend runs this file against
 * them. Run it with the source launcher: {@code java CheckEncryptedFields.java < input}.
 */
public final class CheckEncryptedFields {

    private static final Pattern VERSION = Pattern.compile("[1-9][0-9]{0,5}");
    private static final Pattern KEY = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern COLUMN = Pattern.compile("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int OK = 0;
    private static final int INVALID_INPUT = 2;
    private static final int MISMATCH = 3;

    private CheckEncryptedFields() {}

    public static void main(String[] args) throws Exception {
        List<String> lines = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (!line.isBlank()) {
                    lines.add(line.strip());
                }
            }
        }
        Map<Integer, byte[]> fieldKeys;
        byte[] indexKey;
        try {
            fieldKeys = fieldKeys(setting(lines, "field-keys", "DENTASOFT_CRYPTO_FIELD_KEYS"));
            indexKey = key(setting(lines, "blind-index-key", "DENTASOFT_CRYPTO_BLIND_INDEX_KEY"),
                    "DENTASOFT_CRYPTO_BLIND_INDEX_KEY");
        } catch (IllegalArgumentException e) {
            System.out.println("  FAIL " + e.getMessage());
            System.exit(INVALID_INPUT);
            return;
        }
        int result = OK;
        for (String line : lines) {
            if (line.startsWith("field-keys=") || line.startsWith("blind-index-key=")) {
                continue;
            }
            int status = check(line, fieldKeys, indexKey);
            // Invalid input wins: then nothing can be said about the keys.
            if (status == INVALID_INPUT || (status == MISMATCH && result == OK)) {
                result = status;
            }
        }
        System.exit(result);
    }

    /** One value: prints whether it decrypts, and whether its blind index matches. Never prints the value. */
    private static int check(String line, Map<Integer, byte[]> fieldKeys, byte[] indexKey) {
        String[] parts = line.split("\\|", -1);
        if (parts.length != 4 || !COLUMN.matcher(parts[1]).matches()) {
            System.out.println("  FAIL a line of the input is not <clinic>|<table.column>|<value>|<index>");
            return INVALID_INPUT;
        }
        String column = parts[1];
        String clinic;
        try {
            clinic = UUID.fromString(parts[0]).toString();
        } catch (IllegalArgumentException e) {
            System.out.println("  FAIL " + column + ": the clinic is not a UUID");
            return INVALID_INPUT;
        }
        String plaintext;
        try {
            plaintext = decrypt(parts[2], clinic, column, fieldKeys);
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            System.out.println("  FAIL " + column + " does not decrypt with these keys");
            return MISMATCH;
        }
        System.out.println("  ok   " + column + " decrypts with these keys");
        if (parts[3].isEmpty()) {
            return OK;
        }
        if (!HASH.matcher(parts[3]).matches() || !MessageDigest.isEqual(
                parts[3].getBytes(StandardCharsets.US_ASCII),
                blindIndex(plaintext, clinic, column, indexKey).getBytes(StandardCharsets.US_ASCII))) {
            System.out.println("  FAIL " + column + "_hash does not match the blind index key");
            return MISMATCH;
        }
        System.out.println("  ok   " + column + "_hash matches the blind index key");
        return OK;
    }

    private static String decrypt(String stored, String clinic, String column, Map<Integer, byte[]> fieldKeys)
            throws GeneralSecurityException {
        int separator = stored.indexOf(':');
        if (!stored.startsWith("v") || separator < 0) {
            throw new IllegalArgumentException("not an encrypted value");
        }
        String version = stored.substring(1, separator);
        if (!VERSION.matcher(version).matches()) {
            throw new IllegalArgumentException("not an encrypted value");
        }
        byte[] key = fieldKeys.get(Integer.parseInt(version));
        if (key == null) {
            throw new IllegalArgumentException("no key of its version");
        }
        byte[] bytes = Base64.getDecoder().decode(stored.substring(separator + 1));
        if (bytes.length < NONCE_BYTES + TAG_BITS / Byte.SIZE) {
            throw new IllegalArgumentException("not an encrypted value");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
                Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES));
        cipher.updateAAD(("v" + version + "|" + clinic + "|" + column).getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(bytes, NONCE_BYTES, bytes.length - NONCE_BYTES), StandardCharsets.UTF_8);
    }

    private static String blindIndex(String value, String clinic, String column, byte[] indexKey) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(indexKey, "HmacSHA256"));
            mac.update(column.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            mac.update(clinic.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }

    /** The value of {@code name=} in the input. Errors name the variable, never the value. */
    private static String setting(List<String> lines, String name, String variable) {
        String found = null;
        for (String line : lines) {
            if (line.startsWith(name + "=")) {
                found = line.substring(name.length() + 1);
            }
        }
        if (found == null || found.isEmpty()) {
            throw new IllegalArgumentException(variable + " is missing");
        }
        return found;
    }

    private static Map<Integer, byte[]> fieldKeys(String value) {
        Map<Integer, byte[]> keys = new HashMap<>();
        for (String entry : value.split(",", -1)) {
            int separator = entry.indexOf(':');
            if (separator < 0 || !VERSION.matcher(entry.substring(0, separator)).matches()) {
                throw new IllegalArgumentException(
                        "DENTASOFT_CRYPTO_FIELD_KEYS is not a list of <version>:<64 hexadecimal digits>");
            }
            byte[] key = key(entry.substring(separator + 1), "DENTASOFT_CRYPTO_FIELD_KEYS");
            if (keys.put(Integer.parseInt(entry.substring(0, separator)), key) != null) {
                throw new IllegalArgumentException("DENTASOFT_CRYPTO_FIELD_KEYS has a version twice");
            }
        }
        return keys;
    }

    private static byte[] key(String hex, String variable) {
        if (!KEY.matcher(hex).matches()) {
            throw new IllegalArgumentException(variable + " is not 64 hexadecimal digits");
        }
        return HexFormat.of().parseHex(hex);
    }
}
