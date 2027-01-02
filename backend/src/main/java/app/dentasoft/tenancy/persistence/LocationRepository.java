package app.dentasoft.tenancy.persistence;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/**
 * Treatment rooms of the active clinic: Hibernate and Row Level Security only ever show its own.
 *
 * <p>Names are compared with {@code lower()}, as the unique index on active names does (V003).
 */
public interface LocationRepository extends JpaRepository<Location, UUID> {

    /** The properties a list of rooms may be sorted by. */
    Set<String> SORTABLE = Set.of("name", "status", "createdAt");

    Page<Location> findAllByStatus(LocationStatus status, Pageable pageable);

    boolean existsByStatus(LocationStatus status);

    @Query(
            "SELECT count(l) > 0 FROM Location l WHERE l.status = app.dentasoft.tenancy.persistence.LocationStatus.ACTIVE"
                    + " AND lower(l.name) = lower(:name)")
    boolean existsActiveWithName(String name);

    @Query(
            "SELECT count(l) > 0 FROM Location l WHERE l.status = app.dentasoft.tenancy.persistence.LocationStatus.ACTIVE"
                    + " AND lower(l.name) = lower(:name) AND l.id <> :id")
    boolean existsOtherActiveWithName(String name, UUID id);

    /** The room with {@code id}, locked for sharing ({@code SELECT … FOR SHARE}) until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT l FROM Location l WHERE l.id = :id")
    Optional<Location> lockSharedById(UUID id);

    List<Location> findAllByIdInAndStatus(Collection<UUID> ids, LocationStatus status);
}
