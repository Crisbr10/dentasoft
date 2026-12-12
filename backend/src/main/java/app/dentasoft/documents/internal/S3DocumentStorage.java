package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.DocumentTooLargeException;
import app.dentasoft.documents.DownloadDisposition;
import app.dentasoft.documents.DownloadUrl;
import app.dentasoft.documents.DownloadUrlLifetime;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.documents.StoredObject;
import app.dentasoft.documents.StoredObjectNotFoundException;
import app.dentasoft.tenancy.TenantContext;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.http.ContentDisposition;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

/**
 * {@link DocumentStorage} over the S3 API of AWS SDK v2 (ADR 0032).
 *
 * <ul>
 *   <li>Every object is uploaded with {@code x-amz-server-side-encryption: AES256}, and the upload fails if the
 *       storage does not confirm it: nothing is stored unencrypted without an error.
 *   <li>The SHA-256 is computed locally as the content is sent, and also sent to the storage, which rejects an upload
 *       whose content does not match it.
 *   <li>Download URLs are only for {@code GetObject}. The attachment name and the media type go in the signed query.
 *   <li>No object is ever deleted, nor any ACL or bucket policy written: the bucket stays private as created.
 * </ul>
 *
 * <p>Nothing here logs: exceptions carry the key (identifiers only) and what failed, never the URL nor credentials.
 */
@Component
class S3DocumentStorage implements DocumentStorage {

    /** A neutral name the caller generates (ADR 0032): ASCII letters and digits, dot, hyphen and underscore. */
    private static final Pattern DOWNLOAD_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");

    private final S3Client s3;
    private final S3Presigner presigner;
    private final S3StorageProperties properties;

    S3DocumentStorage(S3Client documentsS3Client, S3Presigner documentsS3Presigner, S3StorageProperties properties) {
        this.s3 = documentsS3Client;
        this.presigner = documentsS3Presigner;
        this.properties = properties;
    }

    @Override
    public StoredObject store(StorageKey key, InputStream content, long sizeBytes, String contentType) {
        requireActiveClinic(key);
        Objects.requireNonNull(content, "content");
        MediaType mediaType = mediaType(contentType);
        if (sizeBytes <= 0) {
            throw new IllegalArgumentException("A document cannot be empty");
        }
        long maxBytes = properties.maxObjectSize().toBytes();
        if (sizeBytes > maxBytes) {
            throw new DocumentTooLargeException(maxBytes);
        }
        MessageDigest sha256 = sha256();
        ExactLengthInputStream exact = new ExactLengthInputStream(content, sizeBytes, sha256);
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.requiredBucket())
                .key(key.value())
                .contentLength(sizeBytes)
                .contentType(mediaType.toString())
                .serverSideEncryption(ServerSideEncryption.AES256)
                .checksumAlgorithm(ChecksumAlgorithm.SHA256)
                // Content is never replaced: a key that already holds an object is refused.
                .ifNoneMatch("*")
                .build();
        PutObjectResponse response;
        try {
            response = s3.putObject(request, RequestBody.fromInputStream(exact, sizeBytes));
        } catch (SdkException | IllegalStateException | UncheckedIOException e) {
            // The SDK reports a body it cannot read again, after ExactLengthInputStream refused it, as an
            // IllegalStateException: the upload is cut short and nothing is stored.
            throw new DocumentStorageException("Could not store " + key, e);
        }
        if (!exact.complete()) {
            throw new DocumentStorageException("The storage did not read the whole content of " + key);
        }
        if (response.serverSideEncryption() != ServerSideEncryption.AES256) {
            throw new DocumentStorageException("The storage did not confirm encryption at rest for " + key);
        }
        byte[] digest = sha256.digest();
        String checksum = response.checksumSHA256();
        if (checksum != null && !checksum.equals(Base64.getEncoder().encodeToString(digest))) {
            throw new DocumentStorageException("The checksum of the storage does not match the content of " + key);
        }
        return new StoredObject(key, sizeBytes, HexFormat.of().formatHex(digest));
    }

    @Override
    public InputStream open(StorageKey key) {
        requireActiveClinic(key);
        try {
            return s3.getObject(get -> get.bucket(properties.requiredBucket()).key(key.value()));
        } catch (NoSuchKeyException e) {
            throw new StoredObjectNotFoundException(key);
        } catch (SdkException e) {
            throw new DocumentStorageException("Could not read " + key, e);
        }
    }

    @Override
    public DownloadUrl downloadUrl(
            StorageKey key,
            String downloadName,
            String contentType,
            DownloadDisposition downloadDisposition,
            DownloadUrlLifetime lifetime) {
        requireActiveClinic(key);
        Duration duration = switch (Objects.requireNonNull(lifetime, "lifetime")) {
            case DEFAULT -> properties.downloadUrlTtl();
            case MAXIMUM -> S3StorageProperties.MAX_DOWNLOAD_URL_TTL;
        };
        if (downloadName == null || !DOWNLOAD_NAME.matcher(downloadName).matches()) {
            throw new IllegalArgumentException("The download name must be a neutral generated name: ASCII letters and"
                    + " digits, '.', '-' and '_', up to 100, starting with a letter or digit");
        }
        ContentDisposition.Builder builder = switch (Objects.requireNonNull(downloadDisposition, "disposition")) {
            case ATTACHMENT -> ContentDisposition.attachment();
            case INLINE -> ContentDisposition.inline();
        };
        String disposition = builder.filename(downloadName).build().toString();
        String type = mediaType(contentType).toString();
        GetObjectRequest get = GetObjectRequest.builder()
                .bucket(properties.requiredBucket())
                .key(key.value())
                .responseContentDisposition(disposition)
                .responseContentType(type)
                .build();
        try {
            PresignedGetObjectRequest presigned = presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .getObjectRequest(get)
                    .signatureDuration(duration)
                    .build());
            return new DownloadUrl(presigned.url().toURI(), presigned.expiration());
        } catch (SdkException | URISyntaxException e) {
            throw new DocumentStorageException("Could not sign a download URL for " + key, e);
        }
    }

    private static void requireActiveClinic(StorageKey key) {
        Objects.requireNonNull(key, "key");
        if (!key.clinicId().equals(TenantContext.current())) {
            throw new IllegalArgumentException("The storage key belongs to another clinic");
        }
    }

    private static MediaType mediaType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("The media type is required");
        }
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException e) {
            throw new IllegalArgumentException("The media type is not valid");
        }
        if (mediaType.isWildcardType() || mediaType.isWildcardSubtype()) {
            throw new IllegalArgumentException("The media type must be concrete");
        }
        return mediaType;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }
}
