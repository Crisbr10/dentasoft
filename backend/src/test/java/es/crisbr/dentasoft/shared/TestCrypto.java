package es.crisbr.dentasoft.shared;

import es.crisbr.dentasoft.WithTestEnvironment;

/**
 * The cipher and the blind index of the tests, with the test-only keys of {@link WithTestEnvironment}: the same ones
 * the application context of an integration test uses, for unit tests of other modules, which cannot build them.
 */
public final class TestCrypto {

    private static final CryptoProperties PROPERTIES = new CryptoProperties(
            WithTestEnvironment.CRYPTO_FIELD_KEYS,
            Integer.valueOf(WithTestEnvironment.CRYPTO_ACTIVE_FIELD_KEY),
            WithTestEnvironment.CRYPTO_BLIND_INDEX_KEY);

    private TestCrypto() {}

    public static FieldCipher cipher() {
        return new FieldCipher(PROPERTIES);
    }

    public static BlindIndex blindIndex() {
        return new BlindIndex(PROPERTIES);
    }
}
