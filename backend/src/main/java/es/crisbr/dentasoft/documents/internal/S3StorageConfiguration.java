package es.crisbr.dentasoft.documents.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The S3 client and the presigner of download URLs, from {@link S3StorageProperties} only. Neither connects when it is
 * created: the application starts even if the storage is down, and fails on the first call.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(S3StorageProperties.class)
class S3StorageConfiguration {

    @Bean(destroyMethod = "close")
    S3Client documentsS3Client(S3StorageProperties properties) {
        return client(properties);
    }

    @Bean(destroyMethod = "close")
    S3Presigner documentsS3Presigner(S3StorageProperties properties) {
        return presigner(properties);
    }

    /**
     * The client of the storage. Checksums are only sent when an operation requires them, or when it asks for one, as
     * {@link S3DocumentStorage#store} does: several S3-compatible services reject the ones the SDK adds by default.
     */
    static S3Client client(S3StorageProperties properties) {
        var builder = S3Client.builder()
                .region(Region.of(properties.requiredRegion()))
                .credentialsProvider(credentials(properties))
                .forcePathStyle(properties.pathStyle())
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        properties.endpointUri().ifPresent(builder::endpointOverride);
        return builder.build();
    }

    /** The presigner, for the endpoint the browser reaches: its host is part of every signature. */
    static S3Presigner presigner(S3StorageProperties properties) {
        var builder = S3Presigner.builder()
                .region(Region.of(properties.requiredRegion()))
                .credentialsProvider(credentials(properties))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.pathStyle())
                        .build());
        properties.presignEndpointUri().ifPresent(builder::endpointOverride);
        return builder.build();
    }

    private static StaticCredentialsProvider credentials(S3StorageProperties properties) {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(properties.requiredAccessKey(), properties.requiredSecretKey()));
    }
}
