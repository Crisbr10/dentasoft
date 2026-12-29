package app.dentasoft.scheduling.persistence;

import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.VisitType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/**
 * The active clinic's appointments: Hibernate and Row Level Security only ever show its own. Appointments are never
 * deleted (V027), and this repository is audited ({@code @AuditedEntity}): no bulk updates. Only {@code
 * AppointmentWriter} writes them, as it also checks what the database does not.
 */
public interface AppointmentRepository extends JpaRepository<Appointment, UUID>, JpaSpecificationExecutor<Appointment> {

    /** The properties a list of appointments may be sorted by. */
    Set<String> SORTABLE = Set.of("startsAt", "status", "visitType");

    /** The same statuses and interval as the exclusion constraints (V027), leaving out one appointment. */
    String KEEPS_SLOT_AND_OVERLAPS = " AND a.status NOT IN (app.dentasoft.scheduling.AppointmentStatus.CANCELLED,"
            + " app.dentasoft.scheduling.AppointmentStatus.NO_SHOW)"
            + " AND a.startsAt < :endsAt AND a.endsAt > :startsAt AND a.id <> :except";

    /** The appointments that keep their slot and overlap the interval, whose end is not included, by start. */
    String KEEPS_SLOT_IN = "SELECT a FROM Appointment a WHERE a.status NOT IN"
            + " (app.dentasoft.scheduling.AppointmentStatus.CANCELLED, app.dentasoft.scheduling.AppointmentStatus.NO_SHOW)"
            + " AND a.startsAt < :to AND a.endsAt > :from";

    /** Those that keep their slot and overlap the interval, by start: what a block of the whole clinic covers. */
    @Query(KEEPS_SLOT_IN + " ORDER BY a.startsAt, a.id")
    List<Appointment> findAllKeepingSlotBetween(Instant from, Instant to);

    /** As {@link #findAllKeepingSlotBetween}, of one practitioner, special cases included. */
    @Query(KEEPS_SLOT_IN + " AND a.practitionerRoleId = :practitionerRoleId ORDER BY a.startsAt, a.id")
    List<Appointment> findAllKeepingSlotWithPractitioner(UUID practitionerRoleId, Instant from, Instant to);

    /** As {@link #findAllKeepingSlotBetween}, in one room. */
    @Query(KEEPS_SLOT_IN + " AND a.locationId = :locationId ORDER BY a.startsAt, a.id")
    List<Appointment> findAllKeepingSlotInRoom(UUID locationId, Instant from, Instant to);

    /** The appointment that the request with this key gave (V032). */
    Optional<Appointment> findByIdempotencyKey(UUID idempotencyKey);

    /** Every appointment of the patient, oldest first, whatever its status: for the patient's data export. */
    List<Appointment> findAllByPatientIdOrderByStartsAtAscIdAsc(UUID patientId);

    /**
     * As {@link #findAllByPatientIdOrderByStartsAtAscIdAsc}, for a patient who is <em>blocked</em> (M04-T08, ADR 0039),
     * for the legal export only: native SQL, which the entity's {@code @SQLRestriction} does not filter. It still
     * finds nothing of a patient who is not blocked, and Row Level Security keeps it to the active clinic.
     */
    @Query(value = """
            SELECT * FROM appointment
            WHERE patient_id = :patientId AND patient_is_blocked(tenant_id, patient_id)
            ORDER BY starts_at, id
            """, nativeQuery = true)
    List<Appointment> findAllOfBlockedPatient(UUID patientId);

    /**
     * Whether the room has an appointment that keeps its slot and overlaps the interval, whose end is not included.
     *
     * @param except the appointment that is changing, which does not clash with itself; any other id for a new one
     */
    @Query("SELECT count(a) > 0 FROM Appointment a WHERE a.locationId = :locationId" + KEEPS_SLOT_AND_OVERLAPS)
    boolean existsActiveInRoom(UUID locationId, Instant startsAt, Instant endsAt, UUID except);

    /** As {@link #existsActiveInRoom}, for a practitioner: special cases count too. */
    @Query("SELECT count(a) > 0 FROM Appointment a WHERE a.practitionerRoleId = :practitionerRoleId"
            + KEEPS_SLOT_AND_OVERLAPS)
    boolean existsActiveWithPractitioner(UUID practitionerRoleId, Instant startsAt, Instant endsAt, UUID except);

    /** How many appointments start in the period, by visit type and status; combinations without any are left out. */
    @Query("SELECT a.visitType AS visitType, a.status AS status, count(a) AS total FROM Appointment a"
            + " WHERE a.startsAt >= :from AND a.startsAt < :to GROUP BY a.visitType, a.status"
            + " ORDER BY a.visitType, a.status")
    List<StatusCount> countByVisitTypeAndStatus(Instant from, Instant to);

    /** When the patient's last appointment with one of {@code statuses} started. */
    @Query("SELECT max(a.startsAt) FROM Appointment a WHERE a.patientId = :patientId AND a.status IN :statuses")
    Optional<Instant> findLastStartOfPatient(UUID patientId, Collection<AppointmentStatus> statuses);

    /** Whether the patient has an appointment that keeps its slot and has not ended at {@code now}. */
    @Query("SELECT count(a) > 0 FROM Appointment a WHERE a.patientId = :patientId AND a.endsAt > :now"
            + " AND a.status NOT IN (app.dentasoft.scheduling.AppointmentStatus.CANCELLED,"
            + " app.dentasoft.scheduling.AppointmentStatus.NO_SHOW,"
            + " app.dentasoft.scheduling.AppointmentStatus.FULFILLED)")
    boolean existsUpcomingOfPatient(UUID patientId, Instant now);

    /**
     * The patient's appointments that nobody has closed yet, whatever their day, by start. Rows and not entities, so
     * it always says what the database has now, whatever the transaction read before.
     */
    @Query("SELECT new app.dentasoft.scheduling.persistence.AppointmentRepository$OpenAppointment("
            + "a.id, a.version, a.practitionerRoleId, a.locationId, a.startsAt, a.endsAt, a.status) FROM Appointment a"
            + " WHERE a.patientId = :patientId"
            + " AND a.status NOT IN (app.dentasoft.scheduling.AppointmentStatus.CANCELLED,"
            + " app.dentasoft.scheduling.AppointmentStatus.NO_SHOW,"
            + " app.dentasoft.scheduling.AppointmentStatus.FULFILLED)"
            + " ORDER BY a.startsAt, a.id")
    List<OpenAppointment> findOpenOfPatient(UUID patientId);

    /**
     * How many scheduled or confirmed appointments that have not ended at {@code now} each patient has; patients
     * without any are left out.
     *
     * @param startedAfter no appointment that started before it can go on at {@code now}: it lets the query use the
     *     index by start
     */
    @Query("SELECT a.patientId AS patientId, count(a) AS total FROM Appointment a"
            + " WHERE a.startsAt >= :startedAfter AND a.endsAt > :now"
            + " AND a.status IN (app.dentasoft.scheduling.AppointmentStatus.SCHEDULED,"
            + " app.dentasoft.scheduling.AppointmentStatus.CONFIRMED) GROUP BY a.patientId")
    List<PatientCount> countUpcomingByPatient(Instant startedAfter, Instant now);

    /** One row of {@link #countUpcomingByPatient}. */
    interface PatientCount {

        UUID getPatientId();

        long getTotal();
    }

    /** A row of {@link #findOpenOfPatient}. */
    record OpenAppointment(
            UUID id,
            Long version,
            UUID practitionerRoleId,
            @Nullable UUID locationId,
            Instant startsAt,
            Instant endsAt,
            AppointmentStatus status) {}

    /** One row of {@link #countByVisitTypeAndStatus}. */
    interface StatusCount {

        VisitType getVisitType();

        AppointmentStatus getStatus();

        long getTotal();
    }
}
