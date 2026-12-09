package es.crisbr.dentasoft.documents.persistence;

import es.crisbr.dentasoft.documents.StorageKey;
import es.crisbr.dentasoft.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;

/**
 * An object stored without its document ({@code storage_orphan}, V025, ADR 0033): the insert of the document failed
 * after the upload. The physical deletion (M04-T08) removes it. Only inserted; the key holds identifiers only.
 */
@Entity
@Table(name = "storage_orphan")
public class StorageOrphan extends TenantScopedEntity {

    /** Why the object has no document. */
    public enum Reason {
        /** The document's row could not be saved after its content was stored. */
        DOCUMENT_NOT_SAVED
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

    public String getStorageKey() {
        return storageKey;
    }

    public Reason getReason() {
        return reason;
    }
}
