package es.crisbr.dentasoft.documents.persistence;

import es.crisbr.dentasoft.documents.StorageKey;
import es.crisbr.dentasoft.tenancy.TenantIsolationTest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;

/** A clinic never reads nor changes another clinic's stored objects without a document (V025, M05-T02). */
class StorageOrphanIsolationTests extends TenantIsolationTest<StorageOrphan> {

    @Autowired
    private StorageOrphanRepository orphans;

    @Override
    protected JpaRepository<StorageOrphan, UUID> repository() {
        return orphans;
    }

    @Override
    protected String table() {
        return "storage_orphan";
    }

    @Override
    protected StorageOrphan newEntity(int n) {
        return StorageOrphan.documentNotSaved(StorageKey.forDocument(UUID.randomUUID(), UUID.randomUUID()));
    }

    /** An orphan has nothing to change (every column is {@code updatable = false}): only the JPQL update is tried. */
    @Override
    protected void modify(StorageOrphan orphan) {}
}
