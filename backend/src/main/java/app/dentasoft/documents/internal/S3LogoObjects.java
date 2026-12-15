package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.StorageKey;
import java.util.Objects;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * {@link LogoObjects} over the S3 API (ADR 0036). Deleting an object that is not there is not an error. If the bucket
 * keeps versions, the provider keeps the previous one: the storage of Dentasoft is created without versioning.
 */
@Component
class S3LogoObjects implements LogoObjects {

    private final S3Client s3;
    private final S3StorageProperties properties;

    S3LogoObjects(S3Client documentsS3Client, S3StorageProperties properties) {
        this.s3 = documentsS3Client;
        this.properties = properties;
    }

    @Override
    public void delete(StorageKey key) {
        LogoObjects.requireLogoOfActiveClinic(Objects.requireNonNull(key, "key"));
        try {
            s3.deleteObject(delete -> delete.bucket(properties.requiredBucket()).key(key.value()));
        } catch (SdkException e) {
            throw new DocumentStorageException("Could not delete " + key, e);
        }
    }
}
