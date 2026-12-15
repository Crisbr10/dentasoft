package app.dentasoft.documents.persistence;

import app.dentasoft.documents.ClinicLogoStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/**
 * The active clinic's logos: Hibernate and Row Level Security only ever show its own. The repository is audited
 * ({@code @AuditedEntity}): logos are deleted one by one, never with a bulk query.
 */
public interface ClinicLogoRepository extends JpaRepository<ClinicLogo, UUID> {

    /** The clinic's logo in this status: at most one is CLEAN and one PENDING_SCAN (V026). */
    Optional<ClinicLogo> findByStatus(ClinicLogoStatus status);

    /** Every logo of the clinic, newest first. */
    List<ClinicLogo> findAllByOrderByCreatedAtDescIdDesc();

    /** The pending logos due for another try, oldest first. */
    List<ClinicLogo> findByStatusAndNextScanAtLessThanEqualOrderByNextScanAt(
            ClinicLogoStatus status, Instant now, Limit limit);

    /** Every logo of the clinic, newest first, locked until the transaction ends: to replace or remove them. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from ClinicLogo l order by l.createdAt desc, l.id desc")
    List<ClinicLogo> findAllForUpdate();

    /** The logo, locked until the transaction ends: for a scan result or a removal. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from ClinicLogo l where l.id = :id")
    Optional<ClinicLogo> findForUpdate(UUID id);
}
