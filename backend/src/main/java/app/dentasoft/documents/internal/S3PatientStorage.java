package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.patients.PatientStorage;
import app.dentasoft.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.DeleteMarkerEntry;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.ObjectVersion;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link PatientStorage} over the S3 API (M04-T08, ADR 0039): what destroying a patient does in the bucket. Like {@link
 * S3LogoObjects}, the deletion is bounded to what it is for, and {@code DocumentStorage} still has no deletion.
 *
 * <ul>
 *   <li>The objects of a patient are the ones under {@code {clinic}/patients/{patient}/}, with the clinic of the
 *       {@link TenantContext} and the patient's UUID: no other text goes into the prefix. They are listed by that exact
 *       prefix, page by page, and deleted in batches of at most 1000. A listed key that does not start with the prefix
 *       is never deleted: the deletion stops with an error.
 *   <li>Every <em>version</em> is deleted, not only the current object: the bucket of the environment keeps versions
 *       ({@code infra/compose.yml}), where deleting a key only adds a delete marker and the content stays readable.
 *       Versions and delete markers go by their version id, which also empties a bucket without versioning.
 *   <li>The record of a destruction is {@code {clinic}/erasures/{erasure}.json}: identifiers and dates only, uploaded
 *       with {@code x-amz-server-side-encryption: AES256} as {@link S3DocumentStorage#store} does, and the upload fails if
 *       the storage does not confirm it. Its last field, {@code signature}, is the HMAC-SHA256 with {@code
 *       DENTASOFT_ERASURE_RECORD_KEY} of the record without it, which is checked before a restore reapplies it.
 * </ul>
 *
 * <p>Nothing here logs: exceptions carry identifiers and what failed, never content nor credentials.
 */
@Component
class S3PatientStorage implements PatientStorage {

    /** The most keys S3 lists in a page and deletes in one request. */
    static final int MAX_KEYS = 1000;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final S3Client s3;
    private final S3StorageProperties properties;
    private final ErasureRecordProperties records;
    private final int pageSize;

    @Autowired
    S3PatientStorage(S3Client documentsS3Client, S3StorageProperties properties, ErasureRecordProperties records) {
        this(documentsS3Client, properties, records, MAX_KEYS);
    }

    /** With smaller pages, so a test pages through a few objects as production does through thousands. */
    S3PatientStorage(S3Client s3, S3StorageProperties properties, ErasureRecordProperties records, int pageSize) {
        if (pageSize < 1 || pageSize > MAX_KEYS) {
            throw new IllegalArgumentException("A page has between 1 and " + MAX_KEYS + " keys");
        }
        this.s3 = s3;
        this.properties = properties;
        this.records = records;
        this.pageSize = pageSize;
    }

    @Override
    public void deleteAllOf(UUID patientId) {
        Objects.requireNonNull(patientId, "patientId");
        String prefix = patientPrefix(TenantContext.current(), patientId);
        try {
            deleteVersions(prefix, key -> key.startsWith(prefix), "the objects of patient " + patientId);
        } catch (SdkException e) {
            throw new DocumentStorageException("Could not delete the objects of patient " + patientId, e);
        }
    }

    @Override
    public void withdrawDestruction(UUID erasureId) {
        Objects.requireNonNull(erasureId, "erasureId");
        String key = erasureKey(TenantContext.current(), erasureId);
        try {
            deleteVersions(key, key::equals, "the record of erasure " + erasureId);
        } catch (SdkException e) {
            throw new DocumentStorageException("Could not withdraw the record of erasure " + erasureId, e);
        }
    }

    /**
     * Deletes every version and delete marker listed under the prefix whose key the filter accepts, page by page. A
     * key the listing returns outside the prefix stops everything: nothing else is deleted.
     */
    private void deleteVersions(String prefix, Predicate<String> accepted, String what) {
        String bucket = properties.requiredBucket();
        @Nullable String keyMarker = null;
        @Nullable String versionMarker = null;
        do {
            ListObjectVersionsResponse page = s3.listObjectVersions(ListObjectVersionsRequest.builder()
                    .bucket(bucket)
                    .prefix(prefix)
                    .maxKeys(pageSize)
                    .keyMarker(keyMarker)
                    .versionIdMarker(versionMarker)
                    .build());
            List<ObjectIdentifier> batch = new ArrayList<>(
                    page.versions().size() + page.deleteMarkers().size());
            for (ObjectVersion version : page.versions()) {
                add(batch, prefix, accepted, version.key(), version.versionId());
            }
            for (DeleteMarkerEntry marker : page.deleteMarkers()) {
                add(batch, prefix, accepted, marker.key(), marker.versionId());
            }
            delete(bucket, batch, what);
            if (!Boolean.TRUE.equals(page.isTruncated())) {
                return;
            }
            keyMarker = page.nextKeyMarker();
            versionMarker = page.nextVersionIdMarker();
            if (keyMarker == null) {
                throw new DocumentStorageException(
                        "The storage did not say where the next page of " + what + " starts");
            }
        } while (true);
    }

    @Override
    public void storeDestruction(Destruction destruction) {
        Objects.requireNonNull(destruction, "destruction");
        UUID clinic = TenantContext.current();
        String key = erasureKey(clinic, destruction.erasureId());
        byte[] json = signedJson(clinic, destruction, records.secret());
        PutObjectResponse response;
        try {
            response = s3.putObject(
                    put -> put.bucket(properties.requiredBucket())
                            .key(key)
                            .contentType("application/json")
                            .serverSideEncryption(ServerSideEncryption.AES256)
                            .checksumAlgorithm(ChecksumAlgorithm.SHA256),
                    RequestBody.fromBytes(json));
        } catch (SdkException e) {
            throw new DocumentStorageException("Could not store the record of erasure " + destruction.erasureId(), e);
        }
        if (response.serverSideEncryption() != ServerSideEncryption.AES256) {
            throw new DocumentStorageException(
                    "The storage did not confirm encryption at rest for the record of erasure "
                            + destruction.erasureId());
        }
    }

    /** The prefix of the patient's objects, made only of the clinic's and the patient's UUIDs. */
    static String patientPrefix(UUID clinic, UUID patient) {
        return clinic + "/patients/" + patient + "/";
    }

    /** The key of a destruction's record. */
    static String erasureKey(UUID clinic, UUID erasure) {
        return clinic + "/erasures/" + erasure + ".json";
    }

    /**
     * The record as it is stored and as {@code reapply_patient_destruction} (V030) reads it: identifiers, dates and the
     * legal basis, which is a code. Keys in the order of {@code docs/operaciones/copias-y-monitorizacion.md}.
     */
    static byte[] destructionJson(UUID clinic, Destruction destruction) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("erasureId", destruction.erasureId().toString());
        record.put("clinicId", clinic.toString());
        record.put("patientId", destruction.patientId().toString());
        record.put("legalBasis", destruction.legalBasis());
        record.put("lastCareDate", destruction.lastCareDate().toString());
        record.put("retentionYears", destruction.retentionYears());
        record.put("eligibleFrom", destruction.eligibleFrom().toString());
        record.put("blockedAt", destruction.blockedAt().toString());
        record.put("blockedBy", destruction.blockedBy().toString());
        record.put("blockingMonths", destruction.blockingMonths());
        record.put("destroyedAt", destruction.destroyedAt().toString());
        record.put("destroyedBy", destruction.destroyedBy().toString());
        try {
            return JSON.writeValueAsBytes(record);
        } catch (JacksonException e) {
            throw new IllegalStateException("A destruction record is always serializable", e);
        }
    }

    /**
     * The record with its signature as last field: {@code {...,"signature":"<64 hexadecimal digits>"}}, where the
     * signature is the HMAC-SHA256 of exactly the bytes of {@link #destructionJson}. Whoever checks it takes that field
     * out and signs what is left.
     */
    static byte[] signedJson(UUID clinic, Destruction destruction, SecretKey key) {
        byte[] unsigned = destructionJson(clinic, destruction);
        String signature;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            signature = HexFormat.of().formatHex(mac.doFinal(unsigned));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is always available", e);
        }
        String json = new String(unsigned, StandardCharsets.UTF_8);
        return (json.substring(0, json.length() - 1) + ",\"signature\":\"" + signature + "\"}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void add(
            List<ObjectIdentifier> batch,
            String prefix,
            Predicate<String> accepted,
            @Nullable String key,
            @Nullable String versionId) {
        if (key == null || !key.startsWith(prefix)) {
            throw new DocumentStorageException(
                    "The storage listed an object outside the prefix that was asked for:" + " nothing else is deleted");
        }
        if (accepted.test(key)) {
            batch.add(ObjectIdentifier.builder().key(key).versionId(versionId).build());
        }
    }

    private void delete(String bucket, List<ObjectIdentifier> batch, String what) {
        if (batch.isEmpty()) {
            return;
        }
        DeleteObjectsResponse response = s3.deleteObjects(request ->
                request.bucket(bucket).delete(delete -> delete.objects(batch).quiet(true)));
        if (response.hasErrors() && !response.errors().isEmpty()) {
            throw new DocumentStorageException("The storage could not delete "
                    + response.errors().size() + " of " + batch.size() + " versions of " + what);
        }
    }
}
