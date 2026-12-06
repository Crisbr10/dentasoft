package es.crisbr.dentasoft.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class CryptoPropertiesTests {

    private static final String KEY_1 = "01".repeat(32);
    private static final String KEY_2 = "02".repeat(32);
    private static final String INDEX_KEY = "0a".repeat(32);

    private static final String FIELD_KEYS = "dentasoft.crypto.field-keys=";
    private static final String ACTIVE = "dentasoft.crypto.active-field-key=";
    private static final String INDEX = "dentasoft.crypto.blind-index-key=";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void bindsTheKeysByVersion() {
        runner.withPropertyValues(FIELD_KEYS + "1:" + KEY_1 + ", 2:" + KEY_2, ACTIVE + "2", INDEX + INDEX_KEY)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    CryptoProperties properties = context.getBean(CryptoProperties.class);
                    assertThat(properties.fieldKeysByVersion()).containsOnlyKeys(1, 2);
                    assertThat(properties.activeFieldKey()).isEqualTo(2);
                });
    }

    @Test
    void failsToStartWithoutTheKeysAndNamesTheVariable() {
        runner.withPropertyValues(ACTIVE + "1", INDEX + INDEX_KEY)
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_CRYPTO_FIELD_KEYS"));
        runner.withPropertyValues(FIELD_KEYS + "1:" + KEY_1, INDEX + INDEX_KEY)
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY"));
        runner.withPropertyValues(FIELD_KEYS + "1:" + KEY_1, ACTIVE + "1")
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_CRYPTO_BLIND_INDEX_KEY"));
    }

    @Test
    void failsToStartWhenTheActiveVersionHasNoKey() {
        runner.withPropertyValues(FIELD_KEYS + "1:" + KEY_1, ACTIVE + "2", INDEX + INDEX_KEY)
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_CRYPTO_ACTIVE_FIELD_KEY"));
    }

    @Test
    void rejectsMalformedKeysWithoutRepeatingThem() {
        String shortKey = "0c".repeat(31);
        String notHex = "zz" + "0d".repeat(31);
        for (String fieldKeys : new String[] {
            KEY_1, // no version
            "1:" + shortKey,
            "1:" + notHex,
            "0:" + KEY_1,
            "-1:" + KEY_1,
            "x:" + KEY_1,
            "1:" + KEY_1 + ",1:" + KEY_2,
            "1:" + KEY_1 + ",,",
            "1:" + KEY_1 + ":" + KEY_2
        }) {
            runner.withPropertyValues(FIELD_KEYS + fieldKeys, ACTIVE + "1", INDEX + INDEX_KEY)
                    .run(context -> {
                        assertThat(context).as(fieldKeys).hasFailed();
                        assertNoKeyMaterial(context.getStartupFailure(), KEY_1, KEY_2, shortKey, notHex);
                    });
        }
        for (String indexKey : new String[] {"0e".repeat(31), "zz" + "0f".repeat(31)}) {
            runner.withPropertyValues(FIELD_KEYS + "1:" + KEY_1, ACTIVE + "1", INDEX + indexKey)
                    .run(context -> {
                        assertThat(context).as(indexKey).hasFailed();
                        assertNoKeyMaterial(context.getStartupFailure(), KEY_1, indexKey);
                    });
        }
    }

    @Test
    void neverPrintsTheKeys() {
        runner.withPropertyValues(FIELD_KEYS + "1:" + KEY_1, ACTIVE + "1", INDEX + INDEX_KEY)
                .run(context -> assertThat(
                                context.getBean(CryptoProperties.class).toString())
                        .doesNotContain(KEY_1)
                        .doesNotContain(INDEX_KEY)
                        .contains("activeFieldKey=1"));
    }

    private static void assertFailsNaming(Throwable failure, String variable) {
        assertThat(failure).isNotNull().rootCause().hasMessageContaining(variable);
    }

    private static void assertNoKeyMaterial(Throwable failure, String... keys) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            assertThat(String.valueOf(cause.getMessage())).doesNotContain(keys);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CryptoProperties.class)
    static class PropertiesConfiguration {}
}
