package app.dentasoft.documents.internal;

import app.dentasoft.documents.StorageKey;
import app.dentasoft.tenancy.TenantContext;

/**
 * Deletes the objects of the clinic's logo (M05-T06, ADR 0036), and nothing else: {@link app.dentasoft.documents
 * .DocumentStorage} has no deletion on purpose, and the content of a document is never deleted here.
 */
interface LogoObjects {

    /**
     * Deletes the object under {@code key}, if there is one.
     *
     * @throws IllegalArgumentException if {@code key} is not a key of the logo ({@code {clinic}/logo/…} or
     *     {@code {clinic}/logo-uploads/…}) or belongs to another clinic: nothing is deleted
     * @throws app.dentasoft.documents.DocumentStorageException if the storage fails
     */
    void delete(StorageKey key);

    /** The check every implementation makes before deleting anything. */
    static void requireLogoOfActiveClinic(StorageKey key) {
        if (!key.isLogo()) {
            throw new IllegalArgumentException("Only the objects of the clinic's logo can be deleted");
        }
        if (!key.clinicId().equals(TenantContext.current())) {
            throw new IllegalArgumentException("The storage key belongs to another clinic");
        }
    }
}
