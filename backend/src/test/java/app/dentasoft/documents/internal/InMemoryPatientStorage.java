package app.dentasoft.documents.internal;

import app.dentasoft.documents.DocumentStorageException;
import app.dentasoft.documents.InMemoryDocumentStorage;
import app.dentasoft.documents.StorageKey;
import app.dentasoft.patients.PatientStorage;
import app.dentasoft.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * {@link PatientStorage} over {@link InMemoryDocumentStorage}, for the API tests: it deletes what that storage holds
 * under the patient's prefix, keeps the records it is given exactly as {@link S3PatientStorage} would write them
 * ({@link S3PatientStorageTests} covers that one against SeaweedFS), and can be told to fail at either step.
 */
public class InMemoryPatientStorage implements PatientStorage {

    private final InMemoryDocumentStorage storage;
    private final Map<String, byte[]> records = new ConcurrentHashMap<>();
    private final List<UUID> erased = new CopyOnWriteArrayList<>();
    private volatile boolean failingDeletion;
    private volatile boolean failingRecords;
    private volatile boolean failingWithdrawal;
    private volatile boolean failingAfterStoring;

    InMemoryPatientStorage(InMemoryDocumentStorage storage) {
        this.storage = storage;
    }

    /** Registers it, with {@link InMemoryDocumentStorage}, as the storage of the application. */
    @TestConfiguration(proxyBeanMethods = false)
    @Import(InMemoryDocumentStorage.Configuration.class)
    public static class Configuration {
        @Bean
        @Primary
        InMemoryPatientStorage inMemoryPatientStorage(InMemoryDocumentStorage storage) {
            return new InMemoryPatientStorage(storage);
        }
    }

    @Override
    public void deleteAllOf(UUID patientId) {
        String prefix = S3PatientStorage.patientPrefix(TenantContext.current(), patientId);
        if (failingDeletion) {
            throw new DocumentStorageException("Made to fail by the test: " + patientId);
        }
        for (StorageKey key : storage.objects().keySet()) {
            if (key.value().startsWith(prefix)) {
                storage.remove(key);
            }
        }
        erased.add(patientId);
    }

    @Override
    public void storeDestruction(Destruction destruction) {
        UUID clinic = TenantContext.current();
        if (failingRecords) {
            throw new DocumentStorageException("Made to fail by the test: " + destruction.erasureId());
        }
        records.put(
                S3PatientStorage.erasureKey(clinic, destruction.erasureId()),
                S3PatientStorage.destructionJson(clinic, destruction));
        if (failingAfterStoring) {
            throw new DocumentStorageException("Made to fail by the test after storing: " + destruction.erasureId());
        }
    }

    @Override
    public void withdrawDestruction(UUID erasureId) {
        if (failingWithdrawal) {
            throw new DocumentStorageException("Made to fail by the test: " + erasureId);
        }
        records.remove(S3PatientStorage.erasureKey(TenantContext.current(), erasureId));
    }

    /** The record stored for the erasure of the clinic, as JSON, or {@code null} if there is none. */
    public @Nullable String record(UUID clinic, UUID erasure) {
        byte[] json = records.get(S3PatientStorage.erasureKey(clinic, erasure));
        return json == null ? null : new String(json, StandardCharsets.UTF_8);
    }

    /** The keys of the records stored. */
    public List<String> recordKeys() {
        return records.keySet().stream().sorted().toList();
    }

    /** The patients whose objects were deleted, in order. */
    public List<UUID> erased() {
        return List.copyOf(erased);
    }

    /** Makes the deletion of objects fail, or work again. */
    public void failingDeletion(boolean failing) {
        this.failingDeletion = failing;
    }

    /** Makes the storing of records fail, or work again. */
    public void failingRecords(boolean failing) {
        this.failingRecords = failing;
    }

    /** Makes the storing of records fail after the record is stored, as a lost answer of the storage would. */
    public void failingAfterStoring(boolean failing) {
        this.failingAfterStoring = failing;
    }

    /** Makes the withdrawal of records fail, or work again. */
    public void failingWithdrawal(boolean failing) {
        this.failingWithdrawal = failing;
    }

    public void clear() {
        records.clear();
        erased.clear();
        failingDeletion = false;
        failingRecords = false;
        failingWithdrawal = false;
        failingAfterStoring = false;
    }
}
