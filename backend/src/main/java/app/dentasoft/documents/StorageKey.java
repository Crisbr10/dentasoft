package app.dentasoft.documents;

import app.dentasoft.tenancy.TenantContext;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Where a stored object is, made only of identifiers (ADR 0032):
 *
 * <ul>
 *   <li>a document of a patient: {@code {clinic}/patients/{patient}/{document}};
 *   <li>a clinic's logo as uploaded, never served: {@code {clinic}/logo-uploads/{content}} (M05-T06, ADR 0036);
 *   <li>its clean copy, the only one served: {@code {clinic}/logo/{content}}.
 * </ul>
 *
 * A key never holds a file name nor any data of the patient.
 *
 * <p>The clinic always comes from the {@link TenantContext}: a key cannot be built for another clinic, nor parsed from
 * text. {@link DocumentStorage} refuses a key whose clinic is not the active one.
 */
public final class StorageKey {

    /** What the key is of. */
    private enum Kind {
        DOCUMENT,
        LOGO_UPLOAD,
        LOGO
    }

    private final Kind kind;
    private final UUID clinicId;
    private final @Nullable UUID patientId;
    private final UUID documentId;

    private StorageKey(Kind kind, UUID clinicId, @Nullable UUID patientId, UUID documentId) {
        this.kind = kind;
        this.clinicId = clinicId;
        this.patientId = patientId;
        this.documentId = documentId;
    }

    /**
     * The key of a document of a patient of the active clinic.
     *
     * @throws app.dentasoft.tenancy.NoActiveClinicException if no clinic is active
     */
    public static StorageKey forDocument(UUID patientId, UUID documentId) {
        Objects.requireNonNull(patientId, "patientId");
        Objects.requireNonNull(documentId, "documentId");
        return new StorageKey(Kind.DOCUMENT, TenantContext.current(), patientId, documentId);
    }

    /**
     * The key of the active clinic's logo as it was uploaded: checked, never served.
     *
     * @throws app.dentasoft.tenancy.NoActiveClinicException if no clinic is active
     */
    public static StorageKey forLogoUpload(UUID contentId) {
        return new StorageKey(
                Kind.LOGO_UPLOAD, TenantContext.current(), null, Objects.requireNonNull(contentId, "contentId"));
    }

    /**
     * The key of the clean copy of the active clinic's logo: the only one served.
     *
     * @throws app.dentasoft.tenancy.NoActiveClinicException if no clinic is active
     */
    public static StorageKey forLogo(UUID contentId) {
        return new StorageKey(Kind.LOGO, TenantContext.current(), null, Objects.requireNonNull(contentId, "contentId"));
    }

    public UUID clinicId() {
        return clinicId;
    }

    /**
     * The patient of a document's key.
     *
     * @throws IllegalStateException if it is a key of the logo, which has no patient
     */
    public UUID patientId() {
        if (patientId == null) {
            throw new IllegalStateException("A key of the clinic's logo has no patient");
        }
        return patientId;
    }

    /** The last segment of the key: the document's or the logo's content. */
    public UUID documentId() {
        return documentId;
    }

    /** Whether it is a key of the clinic's logo, as uploaded or its clean copy: the only keys that can be deleted. */
    public boolean isLogo() {
        return kind != Kind.DOCUMENT;
    }

    /** The object key in the bucket. */
    public String value() {
        return switch (kind) {
            case DOCUMENT -> clinicId + "/patients/" + patientId + "/" + documentId;
            case LOGO_UPLOAD -> clinicId + "/logo-uploads/" + documentId;
            case LOGO -> clinicId + "/logo/" + documentId;
        };
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof StorageKey key
                && kind == key.kind
                && clinicId.equals(key.clinicId)
                && Objects.equals(patientId, key.patientId)
                && documentId.equals(key.documentId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, clinicId, patientId, documentId);
    }

    /** The object key: identifiers only, safe to log. */
    @Override
    public String toString() {
        return value();
    }
}
