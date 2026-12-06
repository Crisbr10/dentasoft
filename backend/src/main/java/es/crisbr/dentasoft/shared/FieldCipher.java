package es.crisbr.dentasoft.shared;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Encrypts the sensitive fields of a row before they reach the database, with AES-256-GCM (ADR 0026).
 *
 * <p>A stored value is {@code v<version>:<base64>}: the version of the key it was encrypted with, then a random
 * 96-bit nonce, the ciphertext and the 128-bit tag. Equal values are stored differently each time, so they cannot be
 * searched: that is what {@link BlindIndex} is for.
 *
 * <p>The key version, the clinic and the column ({@link EncryptionContext}) are authenticated with the value, without
 * being stored again. A value read from another clinic's row or from another column, or labelled with another
 * version, is rejected instead of decrypted.
 *
 * <p>Rotation: add a key with a new version and make it the active one. New and rewritten values use it; older ones
 * are still read with their own key, which must stay configured while any value uses it.
 *
 * <p>Nothing here logs, and no exception carries a plaintext or a stored value.
 */
@Component
public final class FieldCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String VERSION_PREFIX = "v";
    private static final char SEPARATOR = ':';

    private final Map<Integer, SecretKey> keys;
    private final int activeVersion;
    private final SecureRandom random = new SecureRandom();

    FieldCipher(CryptoProperties properties) {
        this.keys = Map.copyOf(properties.fieldKeysByVersion());
        this.activeVersion = properties.activeFieldKeyVersion();
    }

    /** {@code plaintext} as it is stored in {@code context}'s column, encrypted with the active key. */
    public String encrypt(String plaintext, EncryptionContext context) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] encrypted;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(activeVersion), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(authenticatedData(activeVersion, context));
            encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot encrypt " + context.column(), e);
        }
        byte[] stored = Arrays.copyOf(nonce, NONCE_BYTES + encrypted.length);
        System.arraycopy(encrypted, 0, stored, NONCE_BYTES, encrypted.length);
        return VERSION_PREFIX + activeVersion + SEPARATOR + Base64.getEncoder().encodeToString(stored);
    }

    /**
     * The plaintext of {@code stored}, which must have been encrypted for the same clinic and column.
     *
     * @throws FieldDecryptionException if it is not an encrypted value, its key is not configured, or it was encrypted
     *     for another clinic or column, or changed afterwards
     */
    public String decrypt(String stored, EncryptionContext context) {
        int separator = stored.indexOf(SEPARATOR);
        if (!stored.startsWith(VERSION_PREFIX) || separator < 0) {
            throw failure(context, "the stored value is not an encrypted value", null);
        }
        int version = version(stored.substring(VERSION_PREFIX.length(), separator), context);
        SecretKey key = keys.get(version);
        if (key == null) {
            throw failure(context, "no key of version " + version + " is configured", null);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(stored.substring(separator + 1));
        } catch (IllegalArgumentException e) {
            // Without the cause: its message quotes characters of the value.
            throw failure(context, "the stored value is not an encrypted value", null);
        }
        if (bytes.length < NONCE_BYTES + TAG_BITS / Byte.SIZE) {
            throw failure(context, "the stored value is not an encrypted value", null);
        }
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES));
            cipher.updateAAD(authenticatedData(version, context));
            byte[] plaintext = cipher.doFinal(bytes, NONCE_BYTES, bytes.length - NONCE_BYTES);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw failure(
                    context,
                    "wrong key, or the value belongs to another clinic or column, or it was changed (key version "
                            + version + ")",
                    e);
        }
    }

    private static int version(String text, EncryptionContext context) {
        if (text.isEmpty() || text.length() > 6 || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw failure(context, "the stored value is not an encrypted value", null);
        }
        return Integer.parseInt(text);
    }

    /** What ties a stored value to its key version, clinic and column. None of the three contains a {@code |}. */
    private static byte[] authenticatedData(int version, EncryptionContext context) {
        return (VERSION_PREFIX + version + "|" + context.clinicId() + "|" + context.column())
                .getBytes(StandardCharsets.UTF_8);
    }

    private static FieldDecryptionException failure(
            EncryptionContext context, String reason, @Nullable Throwable cause) {
        return new FieldDecryptionException(context.column(), reason, cause);
    }
}
