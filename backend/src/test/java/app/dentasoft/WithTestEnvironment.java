package app.dentasoft;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;

/**
 * What every non-local profile must receive from the environment: the public URLs, the rate-limit key, the field
 * encryption keys and the keys of the S3 storage (which the local profile needs too), plus a Redis container. Uses the reserved {@code .test} domain so no real host ends up in the tests.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Inherited
@Import(TestRedisConfiguration.class)
@WithTestProperties
public @interface WithTestEnvironment {

    String APP = "https://app.dentasoft.test";
    String API = "https://api.dentasoft.test";
    String AUTH = "https://auth.dentasoft.test";
    String RATE_LIMIT_KEY = "test-only-rate-limit-key-0123456789";

    /** Test-only field encryption keys (ADR 0026): one byte repeated, so nobody takes them for real ones. */
    String CRYPTO_FIELD_KEYS = "1:0101010101010101010101010101010101010101010101010101010101010101";

    String CRYPTO_ACTIVE_FIELD_KEY = "1";
    String CRYPTO_BLIND_INDEX_KEY = "0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a0a";

    /** Test-only key that signs the destruction records (M04-T08, ADR 0039). */
    String ERASURE_RECORD_KEY = "0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e0e";

    /**
     * The S3 storage of documents (ADR 0032). The client does not connect until it is used, so no test needs a storage
     * behind it except those that bring one ({@link TestSeaweedFsContainer}).
     */
    String S3_ENDPOINT = "https://s3.dentasoft.test";

    String S3_REGION = "us-east-1";
    String S3_BUCKET = "dentasoft-test-documents";
    String S3_ACCESS_KEY = TestSeaweedFsContainer.ACCESS_KEY;
    String S3_SECRET_KEY = TestSeaweedFsContainer.SECRET_KEY;

    /**
     * Where no {@code clamd} listens, so a scan finds it down at once and the document stays pending: a {@code clamd}
     * of the developer's machine never scans test documents. The tests of the antivirus bring their own ({@code
     * TestClamavContainer}).
     */
    String CLAMAV_HOST = "127.0.0.1";

    int CLAMAV_PORT = 1;
}
