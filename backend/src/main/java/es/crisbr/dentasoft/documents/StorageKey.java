package es.crisbr.dentasoft.documents;

import es.crisbr.dentasoft.tenancy.TenantContext;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Where the content of a document is stored: {@code {clinic}/patients/{patient}/{document}}, made only of identifiers.
 * A key never holds a file name nor any data of the patient (ADR 0032).
 *
 * <p>The clinic always comes from the {@link TenantContext}: a key cannot be built for another clinic, nor parsed from
 * text. {@link DocumentStorage} refuses a key whose clinic is not the active one.
 */
public final class StorageKey {

    private final UUID clinicId;
    private final UUID patientId;
    private final UUID documentId;

    private StorageKey(UUID clinicId, UUID patientId, UUID documentId) {
        this.clinicId = clinicId;
        this.patientId = patientId;
        this.documentId = documentId;
    }

    /**
     * The key of a document of a patient of the active clinic.
     *
     * @throws es.crisbr.dentasoft.tenancy.NoActiveClinicException if no clinic is active
     */
    public static StorageKey forDocument(UUID patientId, UUID documentId) {
        Objects.requireNonNull(patientId, "patientId");
        Objects.requireNonNull(documentId, "documentId");
        return new StorageKey(TenantContext.current(), patientId, documentId);
    }

    public UUID clinicId() {
        return clinicId;
    }

    public UUID patientId() {
        return patientId;
    }

    public UUID documentId() {
        return documentId;
    }

    /** The object key in the bucket. */
    public String value() {
        return clinicId + "/patients/" + patientId + "/" + documentId;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof StorageKey key
                && clinicId.equals(key.clinicId)
                && patientId.equals(key.patientId)
                && documentId.equals(key.documentId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(clinicId, patientId, documentId);
    }

    /** The object key: identifiers only, safe to log. */
    @Override
    public String toString() {
        return value();
    }
}
