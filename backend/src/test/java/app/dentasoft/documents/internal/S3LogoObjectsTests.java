package app.dentasoft.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import app.dentasoft.TestSeaweedFsContainer;
import app.dentasoft.documents.DocumentStorage;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.tenancy.TenantContext;
import java.io.ByteArrayInputStream;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * {@link S3LogoObjects} against SeaweedFS (M05-T06, ADR 0036): it deletes the objects of the clinic's logo and refuses
 * any other key, a document of a patient above all, which stays where it was.
 */
class S3LogoObjectsTests {

    private static final String BUCKET = "dentasoft-test-documents";
    private static final UUID CLINIC_A = UUID.randomUUID();
    private static final UUID CLINIC_B = UUID.randomUUID();

    private static S3Client s3;
    private static S3Presigner presigner;
    private static DocumentStorage storage;
    private static LogoObjects logos;

    @BeforeAll
    static void startStorage() {
        S3StorageProperties properties = new S3StorageProperties(
                TestSeaweedFsContainer.endpoint(),
                null,
                "us-east-1",
                BUCKET,
                TestSeaweedFsContainer.ACCESS_KEY,
                TestSeaweedFsContainer.SECRET_KEY,
                true,
                Duration.ofMinutes(5),
                DataSize.ofMegabytes(10));
        s3 = S3StorageConfiguration.client(properties);
        presigner = S3StorageConfiguration.presigner(properties);
        storage = new S3DocumentStorage(s3, presigner, properties);
        logos = new S3LogoObjects(s3, properties);
        try {
            s3.createBucket(create -> create.bucket(BUCKET));
        } catch (BucketAlreadyOwnedByYouException e) {
            // Created by an earlier test class of the same run.
        }
    }

    @AfterAll
    static void closeClients() {
        s3.close();
        presigner.close();
    }

    @Test
    void deletesTheLogoAsUploadedAndItsCleanCopy() {
        UUID content = UUID.randomUUID();
        StorageKey upload = stored(CLINIC_A, () -> StorageKey.forLogoUpload(content));
        StorageKey clean = stored(CLINIC_A, () -> StorageKey.forLogo(content));

        asClinic(CLINIC_A, () -> {
            logos.delete(upload);
            logos.delete(clean);
            return null;
        });

        assertThat(exists(upload)).isFalse();
        assertThat(exists(clean)).isFalse();
    }

    @Test
    void deletingWhatIsNotThereIsNotAnError() {
        StorageKey missing = asClinic(CLINIC_A, () -> StorageKey.forLogo(UUID.randomUUID()));

        asClinic(CLINIC_A, () -> {
            logos.delete(missing);
            return null;
        });

        assertThat(exists(missing)).isFalse();
    }

    @Test
    void refusesToDeleteADocumentOfAPatient() {
        StorageKey document = stored(CLINIC_A, () -> StorageKey.forDocument(UUID.randomUUID(), UUID.randomUUID()));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> asClinic(CLINIC_A, () -> {
                    logos.delete(document);
                    return null;
                }))
                .withMessageContaining("logo");
        assertThat(exists(document)).isTrue();
    }

    @Test
    void refusesToDeleteAnotherClinicsLogo() {
        StorageKey othersLogo = stored(CLINIC_B, () -> StorageKey.forLogo(UUID.randomUUID()));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> asClinic(CLINIC_A, () -> {
                    logos.delete(othersLogo);
                    return null;
                }));
        assertThat(exists(othersLogo)).isTrue();
    }

    private static StorageKey stored(UUID clinic, Supplier<StorageKey> newKey) {
        byte[] content = {1, 2, 3, 4};
        StorageKey key = asClinic(clinic, newKey);
        asClinic(clinic, () -> storage.store(key, new ByteArrayInputStream(content), content.length, "image/png"));
        return key;
    }

    private static <T> T asClinic(UUID clinic, Supplier<T> action) {
        return TenantContext.callAs(clinic, action::get);
    }

    private static boolean exists(StorageKey key) {
        try {
            s3.headObject(head -> head.bucket(BUCKET).key(key.value()));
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
