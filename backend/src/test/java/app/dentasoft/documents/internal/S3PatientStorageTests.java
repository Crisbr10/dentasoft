package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import app.dentasoft.TestSeaweedFsContainer;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.patients.PatientStorage;
import app.dentasoft.patients.PatientStorage.Destruction;
import app.dentasoft.tenancy.NoActiveClinicException;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.BucketVersioningStatus;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectVersion;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link S3PatientStorage} against SeaweedFS (M04-T08, ADR 0039): it deletes everything of one patient of the active
 * clinic, every version of it, and nothing else; and it stores the record of a destruction, encrypted, with identifiers
 * and dates only.
 */
class S3PatientStorageTests {

    private static final String BUCKET = "dentasoft-test-documents";
    /** A bucket that keeps versions, as the environment's does (infra/compose.yml). */
    private static final String VERSIONED_BUCKET = "dentasoft-test-patients-versioned";

    private static final UUID CLINIC_A = UUID.randomUUID();
    private static final UUID CLINIC_B = UUID.randomUUID();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ErasureRecordProperties RECORD_KEY =
            new ErasureRecordProperties(ErasureRecordSignatureTests.VECTOR_KEY);

    private static S3Client s3;
    private static S3Presigner presigner;
    private static S3StorageProperties properties;
    private static S3StorageProperties versionedProperties;
    private static DocumentStorage documents;
    /** Pages of two keys: a patient's objects span several pages, as thousands do in production. */
    private static PatientStorage patients;

    private static PatientStorage versionedPatients;

    @BeforeAll
    static void startStorage() {
        properties = properties(BUCKET);
        versionedProperties = properties(VERSIONED_BUCKET);
        s3 = S3StorageConfiguration.client(properties);
        presigner = S3StorageConfiguration.presigner(properties);
        documents = new S3DocumentStorage(s3, presigner, properties);
        patients = new S3PatientStorage(s3, properties, RECORD_KEY, 2);
        versionedPatients = new S3PatientStorage(s3, versionedProperties, RECORD_KEY, 2);
        createBucket(BUCKET);
        createBucket(VERSIONED_BUCKET);
        s3.putBucketVersioning(put -> put.bucket(VERSIONED_BUCKET)
                .versioningConfiguration(versioning -> versioning.status(BucketVersioningStatus.ENABLED)));
    }

    @AfterAll
    static void closeClients() {
        s3.close();
        presigner.close();
    }

    @Test
    void deletesEveryObjectOfThePatientAndNothingElse() {
        UUID patient = UUID.randomUUID();
        UUID otherPatient = UUID.randomUUID();
        List<StorageKey> mine = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            mine.add(stored(CLINIC_A, () -> StorageKey.forDocument(patient, UUID.randomUUID())));
        }
        StorageKey othersDocument = stored(CLINIC_A, () -> StorageKey.forDocument(otherPatient, UUID.randomUUID()));
        StorageKey logo = stored(CLINIC_A, () -> StorageKey.forLogo(UUID.randomUUID()));
        StorageKey otherClinicsDocument = stored(CLINIC_B, () -> StorageKey.forDocument(patient, UUID.randomUUID()));
        // The prefix ends with a slash: a key that only starts like the patient's is not theirs.
        String lookalike = CLINIC_A + "/patients/" + patient + "-copy/" + UUID.randomUUID();
        put(BUCKET, lookalike);

        asClinic(CLINIC_A, () -> {
            patients.deleteAllOf(patient);
            return null;
        });

        mine.forEach(key -> assertThat(exists(key.value())).as(key.value()).isFalse());
        assertThat(exists(othersDocument.value())).isTrue();
        assertThat(exists(logo.value())).isTrue();
        assertThat(exists(otherClinicsDocument.value())).isTrue();
        assertThat(exists(lookalike)).isTrue();
    }

    @Test
    void deletesEveryVersionAndDeleteMarkerOfThePatient() {
        UUID patient = UUID.randomUUID();
        UUID otherPatient = UUID.randomUUID();
        String replaced = CLINIC_A + "/patients/" + patient + "/" + UUID.randomUUID();
        String removed = CLINIC_A + "/patients/" + patient + "/" + UUID.randomUUID();
        String others = CLINIC_A + "/patients/" + otherPatient + "/" + UUID.randomUUID();
        put(VERSIONED_BUCKET, replaced);
        put(VERSIONED_BUCKET, replaced);
        put(VERSIONED_BUCKET, removed);
        // Deleting a key of a bucket with versions only adds a delete marker: the content stays.
        s3.deleteObject(delete -> delete.bucket(VERSIONED_BUCKET).key(removed));
        put(VERSIONED_BUCKET, others);
        assertThat(versionsUnder(VERSIONED_BUCKET, CLINIC_A + "/patients/" + patient + "/"))
                .as("what the bucket keeps before")
                .hasSize(4);

        asClinic(CLINIC_A, () -> {
            versionedPatients.deleteAllOf(patient);
            return null;
        });

        assertThat(versionsUnder(VERSIONED_BUCKET, CLINIC_A + "/patients/" + patient + "/"))
                .isEmpty();
        assertThat(versionsUnder(VERSIONED_BUCKET, CLINIC_A + "/patients/" + otherPatient + "/"))
                .hasSize(1);
    }

    @Test
    void deletingWhatIsNotThereIsNotAnError() {
        asClinic(CLINIC_A, () -> {
            patients.deleteAllOf(UUID.randomUUID());
            versionedPatients.deleteAllOf(UUID.randomUUID());
            return null;
        });
    }

    /** The prefix is the active clinic's: with the same patient id, another clinic's objects stay. */
    @Test
    void onlyTheActiveClinicsObjectsAreDeleted() {
        UUID patient = UUID.randomUUID();
        StorageKey mine = stored(CLINIC_A, () -> StorageKey.forDocument(patient, UUID.randomUUID()));
        StorageKey theirs = stored(CLINIC_B, () -> StorageKey.forDocument(patient, UUID.randomUUID()));

        asClinic(CLINIC_B, () -> {
            patients.deleteAllOf(patient);
            return null;
        });

        assertThat(exists(theirs.value())).isFalse();
        assertThat(exists(mine.value())).isTrue();
    }

    /** A listing that returns a key outside the prefix deletes nothing at all, whatever the storage says. */
    @Test
    void neverDeletesAKeyOutsideThePrefix() {
        UUID patient = UUID.randomUUID();
        String inside = CLINIC_A + "/patients/" + patient + "/" + UUID.randomUUID();
        String outside = CLINIC_A + "/patients/" + UUID.randomUUID() + "/" + UUID.randomUUID();
        S3Client lying = mock(S3Client.class);
        when(lying.listObjectVersions(any(ListObjectVersionsRequest.class)))
                .thenReturn(ListObjectVersionsResponse.builder()
                        .versions(
                                ObjectVersion.builder()
                                        .key(inside)
                                        .versionId("v1")
                                        .build(),
                                ObjectVersion.builder()
                                        .key(outside)
                                        .versionId("v2")
                                        .build())
                        .isTruncated(false)
                        .build());

        assertThatExceptionOfType(DocumentStorageException.class)
                .isThrownBy(() -> asClinic(CLINIC_A, () -> {
                    new S3PatientStorage(lying, properties, RECORD_KEY).deleteAllOf(patient);
                    return null;
                }))
                .withMessageContaining("outside the prefix");

        verify(lying, never()).deleteObjects(any(DeleteObjectsRequest.class));
        verify(lying, never()).deleteObjects(ArgumentMatchers.<Consumer<DeleteObjectsRequest.Builder>>any());
    }

    @Test
    void aStorageThatFailsIsADocumentStorageException() {
        S3StorageProperties unreachable = new S3StorageProperties(
                "http://127.0.0.1:1",
                null,
                "us-east-1",
                BUCKET,
                TestSeaweedFsContainer.ACCESS_KEY,
                TestSeaweedFsContainer.SECRET_KEY,
                true,
                Duration.ofMinutes(5),
                DataSize.ofMegabytes(10));
        try (S3Client broken = S3StorageConfiguration.client(unreachable)) {
            PatientStorage storage = new S3PatientStorage(broken, unreachable, RECORD_KEY);

            assertThatExceptionOfType(DocumentStorageException.class)
                    .isThrownBy(() -> asClinic(CLINIC_A, () -> {
                        storage.deleteAllOf(UUID.randomUUID());
                        return null;
                    }));
            assertThatExceptionOfType(DocumentStorageException.class)
                    .isThrownBy(() -> asClinic(CLINIC_A, () -> {
                        storage.storeDestruction(destruction(UUID.randomUUID(), UUID.randomUUID()));
                        return null;
                    }));
        }
    }

    @Test
    void bothNeedAnActiveClinic() {
        assertThatExceptionOfType(NoActiveClinicException.class)
                .isThrownBy(() -> patients.deleteAllOf(UUID.randomUUID()));
        assertThatExceptionOfType(NoActiveClinicException.class)
                .isThrownBy(() -> patients.storeDestruction(destruction(UUID.randomUUID(), UUID.randomUUID())));
        assertThatExceptionOfType(NoActiveClinicException.class)
                .isThrownBy(() -> patients.withdrawDestruction(UUID.randomUUID()));
    }

    /** Identifiers and dates only, in the active clinic's folder of records, encrypted at rest. */
    @Test
    void storesTheRecordOfTheDestruction() throws Exception {
        UUID erasure = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        Destruction destruction = destruction(erasure, patient);

        asClinic(CLINIC_A, () -> {
            patients.storeDestruction(destruction);
            return null;
        });

        String key = CLINIC_A + "/erasures/" + erasure + ".json";
        var head = s3.headObject(h -> h.bucket(BUCKET).key(key));
        assertThat(head.serverSideEncryption()).isEqualTo(ServerSideEncryption.AES256);
        assertThat(head.contentType()).isEqualTo("application/json");
        JsonNode record = JSON.readTree(new String(
                s3.getObjectAsBytes(get -> get.bucket(BUCKET).key(key)).asByteArray(), StandardCharsets.UTF_8));
        assertThat(record.propertyNames())
                .containsExactly(
                        "erasureId",
                        "clinicId",
                        "patientId",
                        "legalBasis",
                        "lastCareDate",
                        "retentionYears",
                        "eligibleFrom",
                        "blockedAt",
                        "blockedBy",
                        "blockingMonths",
                        "destroyedAt",
                        "destroyedBy",
                        "signature");
        assertThat(record.get("erasureId").asString()).isEqualTo(erasure.toString());
        assertThat(record.get("clinicId").asString()).isEqualTo(CLINIC_A.toString());
        assertThat(record.get("patientId").asString()).isEqualTo(patient.toString());
        assertThat(record.get("legalBasis").asString()).isEqualTo("RETENTION_EXPIRED");
        assertThat(record.get("lastCareDate").asString()).isEqualTo("2010-03-01");
        assertThat(record.get("retentionYears").asInt()).isEqualTo(15);
        assertThat(record.get("eligibleFrom").asString()).isEqualTo("2025-03-01");
        assertThat(Instant.parse(record.get("blockedAt").asString())).isEqualTo(destruction.blockedAt());
        assertThat(record.get("blockedBy").asString())
                .isEqualTo(destruction.blockedBy().toString());
        assertThat(record.get("blockingMonths").asInt()).isEqualTo(6);
        assertThat(Instant.parse(record.get("destroyedAt").asString())).isEqualTo(destruction.destroyedAt());
        assertThat(record.get("destroyedBy").asString())
                .isEqualTo(destruction.destroyedBy().toString());
        assertThat(s3.getObjectAsBytes(get -> get.bucket(BUCKET).key(key)).asByteArray())
                .isEqualTo(S3PatientStorage.signedJson(CLINIC_A, destruction, RECORD_KEY.secret()));
    }

    /** Storing the same destruction again, as after a failed attempt, replaces the record. */
    @Test
    void storingTheSameDestructionAgainReplacesIt() {
        UUID erasure = UUID.randomUUID();
        UUID patient = UUID.randomUUID();

        asClinic(CLINIC_A, () -> {
            patients.storeDestruction(destruction(erasure, patient));
            patients.storeDestruction(destruction(erasure, patient));
            return null;
        });

        assertThat(exists(CLINIC_A + "/erasures/" + erasure + ".json")).isTrue();
    }

    /** The records are never under a patient's prefix: destroying a patient does not delete their own record. */
    @Test
    void theRecordSurvivesTheDeletionOfThePatientsObjects() {
        UUID erasure = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        stored(CLINIC_A, () -> StorageKey.forDocument(patient, UUID.randomUUID()));

        asClinic(CLINIC_A, () -> {
            patients.deleteAllOf(patient);
            patients.storeDestruction(destruction(erasure, patient));
            patients.deleteAllOf(patient);
            return null;
        });

        assertThat(exists(CLINIC_A + "/erasures/" + erasure + ".json")).isTrue();
    }

    /**
     * A destruction whose transaction rolled back withdraws its record: every version of that key goes, and nothing
     * else, not even a key that only starts like it.
     */
    @Test
    void withdrawsEveryVersionOfTheRecordAndNothingElse() {
        UUID erasure = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        String key = CLINIC_A + "/erasures/" + erasure + ".json";
        String lookalike = key + ".old";
        put(VERSIONED_BUCKET, lookalike);

        asClinic(CLINIC_A, () -> {
            versionedPatients.storeDestruction(destruction(erasure, UUID.randomUUID()));
            versionedPatients.storeDestruction(destruction(erasure, UUID.randomUUID()));
            versionedPatients.storeDestruction(destruction(other, UUID.randomUUID()));
            return null;
        });
        assertThat(versionsUnder(VERSIONED_BUCKET, key))
                .as("what the bucket keeps before")
                .hasSize(3);

        asClinic(CLINIC_B, () -> {
            versionedPatients.withdrawDestruction(erasure);
            return null;
        });
        assertThat(versionsUnder(VERSIONED_BUCKET, key))
                .as("another clinic withdraws nothing")
                .hasSize(3);

        asClinic(CLINIC_A, () -> {
            versionedPatients.withdrawDestruction(erasure);
            versionedPatients.withdrawDestruction(UUID.randomUUID());
            return null;
        });

        assertThat(versionsUnder(VERSIONED_BUCKET, key))
                .containsExactly(versionsUnder(VERSIONED_BUCKET, lookalike).toArray(String[]::new));
        assertThat(versionsUnder(VERSIONED_BUCKET, CLINIC_A + "/erasures/" + other + ".json"))
                .hasSize(1);
    }

    private static Destruction destruction(UUID erasure, UUID patient) {
        return new Destruction(
                erasure,
                patient,
                "RETENTION_EXPIRED",
                LocalDate.parse("2010-03-01"),
                15,
                LocalDate.parse("2025-03-01"),
                Instant.parse("2026-06-01T09:30:00.123456Z"),
                UUID.randomUUID(),
                6,
                Instant.parse("2026-12-18T10:15:30.654321Z"),
                UUID.randomUUID());
    }

    private static S3StorageProperties properties(String bucket) {
        return new S3StorageProperties(
                TestSeaweedFsContainer.endpoint(),
                null,
                "us-east-1",
                bucket,
                TestSeaweedFsContainer.ACCESS_KEY,
                TestSeaweedFsContainer.SECRET_KEY,
                true,
                Duration.ofMinutes(5),
                DataSize.ofMegabytes(10));
    }

    private static void createBucket(String bucket) {
        try {
            s3.createBucket(create -> create.bucket(bucket));
        } catch (BucketAlreadyOwnedByYouException e) {
            // Created by an earlier test class of the same run.
        }
    }

    private static StorageKey stored(UUID clinic, Supplier<StorageKey> newKey) {
        byte[] content = {1, 2, 3, 4};
        StorageKey key = asClinic(clinic, newKey);
        asClinic(clinic, () -> documents.store(key, new ByteArrayInputStream(content), content.length, "image/png"));
        return key;
    }

    private static void put(String bucket, String key) {
        s3.putObject(put -> put.bucket(bucket).key(key), RequestBody.fromBytes(new byte[] {1, 2, 3}));
    }

    private static <T> T asClinic(UUID clinic, Supplier<T> action) {
        return TenantContext.callAs(clinic, action::get);
    }

    /** Versions and delete markers of a bucket under {@code prefix}. */
    private static List<String> versionsUnder(String bucket, String prefix) {
        ListObjectVersionsResponse listing =
                s3.listObjectVersions(list -> list.bucket(bucket).prefix(prefix));
        List<String> found = new ArrayList<>();
        listing.versions().forEach(version -> found.add(version.key() + "@" + version.versionId()));
        listing.deleteMarkers().forEach(marker -> found.add(marker.key() + "@" + marker.versionId()));
        return found;
    }

    private static boolean exists(String key) {
        try {
            s3.headObject(head -> head.bucket(BUCKET).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }
}
