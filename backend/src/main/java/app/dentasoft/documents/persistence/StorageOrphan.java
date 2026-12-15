package app.dentasoft.documents.persistence;

import app.dentasoft.documents.StorageKey;
import app.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;

/**
 * An object stored without its document ({@code storage_orphan}, V025, ADR 0033): the insert of the document failed
 * after the upload. Also an object of the clinic's logo left without its row, or not deleted (V026, ADR 0036). The physical deletion (M04-T08) removes it. Only inserted; the key holds identifiers only.
 */
@Entity
@Table(name = "storage_orphan")
public class StorageOrphan extends TenantScopedEntity {

    /** Why the object has no document. */
    public enum Reason {
        /** The document's row could not be saved after its content was stored. */
        DOCUMENT_NOT_SAVED,
        /** The logo's row could not be saved after it was stored (M05-T06). */
        LOGO_NOT_SAVED,
        /** An object of a replaced, refused or removed logo could not be deleted (M05-T06). */
        LOGO_NOT_DELETED
    }

    @Column(name = "storage_key", nullable = false, updatable = false, length = 200)
    private String storageKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, updatable = false, length = 30)
    private Reason reason;

    protected StorageOrphan() {}

    private StorageOrphan(String storageKey, Reason reason) {
        this.storageKey = storageKey;
        this.reason = reason;
    }

    /** The object under {@code key} has no document because its row could not be saved. */
    public static StorageOrphan documentNotSaved(StorageKey key) {
        return new StorageOrphan(Objects.requireNonNull(key, "key").value(), Reason.DOCUMENT_NOT_SAVED);
    }

    /** The object under {@code key}, of the logo, has no row because it could not be saved. */
    public static StorageOrphan logoNotSaved(StorageKey key) {
        return new StorageOrphan(requireLogo(key).value(), Reason.LOGO_NOT_SAVED);
    }

    /** The object under {@code key}, of a logo that is gone, could not be deleted. */
    public static StorageOrphan logoNotDeleted(StorageKey key) {
        return new StorageOrphan(requireLogo(key).value(), Reason.LOGO_NOT_DELETED);
    }

    private static StorageKey requireLogo(StorageKey key) {
        if (!Objects.requireNonNull(key, "key").isLogo()) {
            throw new IllegalArgumentException("Not a key of the clinic's logo");
        }
        return key;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public Reason getReason() {
        return reason;
    }
}
