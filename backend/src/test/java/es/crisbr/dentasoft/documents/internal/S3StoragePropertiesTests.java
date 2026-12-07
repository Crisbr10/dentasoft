package es.crisbr.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class S3StoragePropertiesTests {

    private static final String ACCESS_KEY = "test-only-access-key";
    private static final String SECRET_KEY = "test-only-secret-key-0123456789";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class)
            .withPropertyValues(
                    "dentasoft.s3.region=eu-central-1",
                    "dentasoft.s3.bucket=dentasoft-test-documents",
                    "dentasoft.s3.access-key=" + ACCESS_KEY,
                    "dentasoft.s3.secret-key=" + SECRET_KEY);

    @Test
    void bindsWithShortUrlsAndPathStyleByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            S3StorageProperties properties = context.getBean(S3StorageProperties.class);
            assertThat(properties.endpointUri()).isEmpty();
            assertThat(properties.pathStyle()).isTrue();
            assertThat(properties.downloadUrlTtl()).isEqualTo(Duration.ofMinutes(5));
            assertThat(properties.maxObjectSize()).isEqualTo(DataSize.ofMegabytes(100));
        });
    }

    @Test
    void failsToStartWithoutRegionBucketOrKeysAndNamesTheVariable() {
        for (String[] missing : new String[][] {
            {"dentasoft.s3.region", "DENTASOFT_S3_REGION"},
            {"dentasoft.s3.bucket", "DENTASOFT_S3_BUCKET"},
            {"dentasoft.s3.access-key", "DENTASOFT_S3_ACCESS_KEY"},
            {"dentasoft.s3.secret-key", "DENTASOFT_S3_SECRET_KEY"} // gitleaks:allow
        }) {
            runner.withPropertyValues(missing[0] + "=")
                    .run(context -> assertFailsNaming(context.getStartupFailure(), missing[1]));
        }
    }

    @Test
    void refusesLongLivedDownloadUrls() {
        runner.withPropertyValues("dentasoft.s3.download-url-ttl=16m")
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_S3_DOWNLOAD_URL_TTL"));
        runner.withPropertyValues("dentasoft.s3.download-url-ttl=0s")
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_S3_DOWNLOAD_URL_TTL"));
        runner.withPropertyValues("dentasoft.s3.download-url-ttl=15m")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void refusesObjectsAboveASingleUpload() {
        runner.withPropertyValues("dentasoft.s3.max-object-size=6GB")
                .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_S3_MAX_OBJECT_SIZE"));
    }

    @Test
    void refusesEndpointsThatAreNotABareHttpUrlWithoutRepeatingThem() {
        for (String endpoint : new String[] {
            "s3.dentasoft.test", "ftp://s3.dentasoft.test", "https://s3.dentasoft.test/bucket", "https://user@s3.test"
        }) {
            runner.withPropertyValues("dentasoft.s3.endpoint=" + endpoint).run(context -> {
                Throwable failure = context.getStartupFailure();
                assertFailsNaming(failure, "DENTASOFT_S3_ENDPOINT");
                assertThat(messages(failure)).doesNotContain(endpoint);
            });
            runner.withPropertyValues("dentasoft.s3.public-endpoint=" + endpoint)
                    .run(context -> assertFailsNaming(context.getStartupFailure(), "DENTASOFT_S3_PUBLIC_ENDPOINT"));
        }
    }

    @Test
    void neverPrintsTheCredentials() {
        runner.run(
                context -> assertThat(context.getBean(S3StorageProperties.class).toString())
                        .doesNotContain(ACCESS_KEY)
                        .doesNotContain(SECRET_KEY)
                        .contains("dentasoft-test-documents"));
    }

    @Test
    void changingProviderIsChangingTheEndpoint() {
        runner.run(context -> {
            try (S3Client client = S3StorageConfiguration.client(context.getBean(S3StorageProperties.class))) {
                assertThat(client.serviceClientConfiguration().endpointOverride())
                        .as("without an endpoint, Amazon S3 of the region")
                        .isEmpty();
            }
        });
        runner.withPropertyValues("dentasoft.s3.endpoint=https://s3.provider.test")
                .run(context -> {
                    try (S3Client client = S3StorageConfiguration.client(context.getBean(S3StorageProperties.class))) {
                        assertThat(client.serviceClientConfiguration().endpointOverride())
                                .contains(URI.create("https://s3.provider.test"));
                    }
                });
    }

    @Test
    void signsDownloadUrlsForThePublicEndpoint() {
        runner.withPropertyValues(
                        "dentasoft.s3.endpoint=http://seaweedfs.internal.test:8333",
                        "dentasoft.s3.public-endpoint=https://files.dentasoft.test")
                .run(context -> assertThat(presignedHost(context.getBean(S3StorageProperties.class)))
                        .isEqualTo("files.dentasoft.test"));
        runner.withPropertyValues("dentasoft.s3.endpoint=https://s3.provider.test")
                .run(context -> assertThat(presignedHost(context.getBean(S3StorageProperties.class)))
                        .as("without a public endpoint, the endpoint")
                        .isEqualTo("s3.provider.test"));
    }

    private static String presignedHost(S3StorageProperties properties) {
        try (S3Presigner presigner = S3StorageConfiguration.presigner(properties)) {
            return presigner
                    .presignGetObject(presign -> presign.getObjectRequest(get ->
                                    get.bucket("dentasoft-test-documents").key("key"))
                            .signatureDuration(Duration.ofMinutes(1)))
                    .url()
                    .getHost();
        }
    }

    private static void assertFailsNaming(Throwable failure, String variable) {
        assertThat(failure).isNotNull();
        assertThat(messages(failure)).contains(variable);
    }

    private static String messages(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            all.append(cause.getMessage()).append('\n');
        }
        return all.toString();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(S3StorageProperties.class)
    static class PropertiesConfiguration {}
}
