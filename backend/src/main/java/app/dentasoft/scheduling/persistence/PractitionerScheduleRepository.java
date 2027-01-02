package app.dentasoft.scheduling.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * The active clinic's schedule slots that are not removed: Hibernate and Row Level Security only ever show its own.
 * Audited ({@code @AuditedEntity}): no bulk updates nor deletes.
 */
public interface PractitionerScheduleRepository extends JpaRepository<PractitionerSchedule, UUID> {

    /** The slots of a practitioner, by day and time. */
    @Query("SELECT s FROM PractitionerSchedule s WHERE s.practitionerRoleId = :practitionerRoleId"
            + " ORDER BY s.dayOfWeek, s.startTime, s.validFrom")
    List<PractitionerSchedule> findAllOfPractitioner(UUID practitionerRoleId);

    /** The slots of every practitioner valid on some day between {@code from} and {@code to}, both included. */
    @Query(
            "SELECT s FROM PractitionerSchedule s WHERE s.validFrom <= :to AND (s.validTo IS NULL OR s.validTo >= :from)")
    List<PractitionerSchedule> findAllValidBetween(LocalDate from, LocalDate to);

    /** The ids of the practitioners, active or not, with some slot that is valid on {@code day} or later. */
    @Query("SELECT DISTINCT s.practitionerRoleId FROM PractitionerSchedule s"
            + " WHERE s.validTo IS NULL OR s.validTo >= :day")
    Set<UUID> findPractitionersWithScheduleFrom(LocalDate day);
}
