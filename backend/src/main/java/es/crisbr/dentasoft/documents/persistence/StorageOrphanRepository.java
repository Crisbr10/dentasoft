package es.crisbr.dentasoft.documents.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** The active clinic's stored objects without a document. Only inserted (V025). */
public interface StorageOrphanRepository extends JpaRepository<StorageOrphan, UUID> {}
