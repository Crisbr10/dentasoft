package app.dentasoft.scheduling.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * The active clinic's blocks that are not removed: Hibernate and Row Level Security only ever show its own. Audited
 * ({@code @AuditedEntity}): no bulk updates nor deletes.
 */
public interface AvailabilityBlockRepository extends JpaRepository<AvailabilityBlock, UUID> {

    /** The blocks that overlap the interval, whose end is not included, by start. */
    @Query("SELECT b FROM AvailabilityBlock b WHERE b.startsAt < :to AND b.endsAt > :from ORDER BY b.startsAt, b.id")
    List<AvailabilityBlock> findAllOverlapping(Instant from, Instant to);
}
