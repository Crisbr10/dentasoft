package app.dentasoft.scheduling.internal;

import app.dentasoft.audit.AuditEntityType;
import app.dentasoft.audit.AuditedEntityId;
import app.dentasoft.audit.AuditedListRead;
import app.dentasoft.audit.AuditedRead;
import app.dentasoft.patients.PatientNames;
import app.dentasoft.patients.PatientNames.PatientName;
import app.dentasoft.scheduling.AppointmentCount;
import app.dentasoft.scheduling.AppointmentDetails;
import app.dentasoft.scheduling.AppointmentDetails.SpecialCase;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.AppointmentStatusEntry;
import app.dentasoft.scheduling.AppointmentSummary;
import app.dentasoft.scheduling.AppointmentSummary.AppointmentPatient;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import app.dentasoft.scheduling.persistence.AppointmentStatusChangeRepository;
import app.dentasoft.shared.PageLimits;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The active clinic's agenda (M06-T02, ADR 0038). Whoever works with it reads it, gives appointments, changes them and
 * marks special cases: every role but {@code FACTURACION}.
 */
@Service
@PreAuthorize("hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION')")
public class Appointments {

    /** {@code UUID.fromString} also takes shortened ones ({@code 1-1-1-1-1}). */
    private static final Pattern UUID_TEXT = Pattern.compile("\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}");

    private final AppointmentRepository appointments;
    private final AppointmentStatusChangeRepository history;
    private final AppointmentWriter writer;
    private final PatientNames patientNames;

    Appointments(
            AppointmentRepository appointments,
            AppointmentStatusChangeRepository history,
            AppointmentWriter writer,
            PatientNames patientNames) {
        this.appointments = appointments;
        this.history = history;
        this.writer = writer;
        this.patientNames = patientNames;
    }

    /** @throws AppointmentException if the active clinic has no appointment with {@code id} */
    @AuditedRead(AuditEntityType.APPOINTMENT)
    @Transactional(readOnly = true)
    public AppointmentDetails get(@AuditedEntityId UUID id) {
        return details(find(id));
    }

    /**
     * Why the appointment is a special case, without its other texts.
     *
     * @throws AppointmentException if the active clinic has no appointment with {@code id}, or it is an ordinary one
     */
    @AuditedRead(AuditEntityType.APPOINTMENT)
    @Transactional(readOnly = true)
    public SpecialCase markOf(@AuditedEntityId UUID id) {
        SpecialCase mark = specialCase(find(id));
        if (mark == null) {
            throw new AppointmentException(AppointmentProblem.NOT_SPECIAL_CASE);
        }
        return mark;
    }

    /**
     * Every status the appointment has had, oldest first.
     *
     * @throws AppointmentException if the active clinic has no appointment with {@code id}
     */
    @AuditedRead(AuditEntityType.APPOINTMENT)
    @Transactional(readOnly = true)
    public List<AppointmentStatusEntry> statusHistory(@AuditedEntityId UUID id) {
        find(id);
        return history.findAllByAppointmentIdOrderByCreatedAtAscIdAsc(id).stream()
                .map(change -> new AppointmentStatusEntry(
                        change.getFromStatus(),
                        change.getToStatus(),
                        change.getCreatedAt(),
                        change.getCreatedBy(),
                        change.getCancellationOrigin()))
                .toList();
    }

    /**
     * One page of the appointments that match the filter, each with its patient's name. One audit entry covers both: the
     * read of a list of appointments, which already says whose they are.
     *
     * @throws AppointmentException if the period ends before it begins
     */
    @AuditedListRead(AuditEntityType.APPOINTMENT)
    @Transactional(readOnly = true)
    public Page<AppointmentSummary> list(AppointmentFilter filter, Pageable pageable) {
        if (filter.from() != null && filter.to() != null) {
            requirePeriod(filter.from(), filter.to());
        }
        Pageable requested = PageLimits.bounded(pageable, AppointmentRepository.SORTABLE);
        // The id last: rows that tie have no fixed order, so pages could overlap.
        Pageable bounded = PageRequest.of(
                requested.getPageNumber(),
                requested.getPageSize(),
                requested.getSort().and(Sort.by("id")));
        Page<Appointment> page = appointments.findAll(matching(filter), bounded);
        Map<UUID, PatientName> names = patientNames.of(
                page.getContent().stream().map(Appointment::getPatientId).toList());
        // Missing only if the patient was blocked since the page was read: hidden, as any deactivated one.
        return page.map(appointment ->
                summary(appointment, names.getOrDefault(appointment.getPatientId(), PatientName.HIDDEN)));
    }

    /**
     * How many appointments start in the period, by visit type and status. No personal data, so it is not a read to
     * audit.
     *
     * @throws AppointmentException if the period ends before it begins
     */
    @Transactional(readOnly = true)
    public List<AppointmentCount> counts(Instant from, Instant to) {
        requirePeriod(from, to);
        return appointments.countByVisitTypeAndStatus(from, to).stream()
                .map(row -> new AppointmentCount(row.getVisitType(), row.getStatus(), row.getTotal()))
                .toList();
    }

    /**
     * Gives an appointment, or finds the one that the same request already gave.
     *
     * @param idempotencyKey the header as it came, {@code null} if there was none
     * @throws AppointmentException if the key is not one whole UUID, or was used to ask for something else
     */
    @Transactional
    public Booked book(@Nullable String idempotencyKey, Booking booking) {
        // Several headers come joined by commas, so they are no UUID either.
        if (idempotencyKey == null || !UUID_TEXT.matcher(idempotencyKey).matches()) {
            throw new AppointmentException(AppointmentProblem.IDEMPOTENCY_KEY_INVALID);
        }
        AppointmentWriter.Given given = writer.book(UUID.fromString(idempotencyKey), booking);
        return new Booked(given.appointment().getId(), given.repeated() ? null : details(given.appointment()));
    }

    /** @param version the one the client read */
    @Transactional
    public AppointmentDetails move(UUID id, long version, Slot slot) {
        return details(writer.move(id, version, slot));
    }

    /**
     * @param version the one the client read
     * @param locationId the room, or {@code null} to leave it without one
     */
    @Transactional
    public AppointmentDetails assignRoom(UUID id, long version, @Nullable UUID locationId) {
        return details(writer.assignRoom(id, version, locationId));
    }

    /** @param version the one the client read */
    @Transactional
    public AppointmentDetails changeStatus(
            UUID id, long version, AppointmentStatus status, @Nullable String specialCaseReason) {
        return details(writer.changeStatus(id, version, status, specialCaseReason));
    }

    private Appointment find(UUID id) {
        return appointments.findById(id).orElseThrow(() -> new AppointmentException(AppointmentProblem.NOT_FOUND));
    }

    private static void requirePeriod(Instant from, Instant to) {
        if (to.isBefore(from)) {
            throw new AppointmentException(AppointmentProblem.INVALID_PERIOD);
        }
    }

    private static Specification<Appointment> matching(AppointmentFilter filter) {
        return (appointment, query, criteria) -> {
            List<Predicate> all = new ArrayList<>();
            if (filter.from() != null) {
                all.add(criteria.greaterThanOrEqualTo(appointment.get("startsAt"), filter.from()));
            }
            if (filter.to() != null) {
                all.add(criteria.lessThan(appointment.get("startsAt"), filter.to()));
            }
            if (filter.practitionerRoleId() != null) {
                all.add(criteria.equal(appointment.get("practitionerRoleId"), filter.practitionerRoleId()));
            }
            if (filter.locationId() != null) {
                all.add(criteria.equal(appointment.get("locationId"), filter.locationId()));
            }
            if (filter.patientId() != null) {
                all.add(criteria.equal(appointment.get("patientId"), filter.patientId()));
            }
            if (filter.status() != null) {
                all.add(criteria.equal(appointment.get("status"), filter.status()));
            }
            if (filter.visitType() != null) {
                all.add(criteria.equal(appointment.get("visitType"), filter.visitType()));
            }
            return criteria.and(all.toArray(Predicate[]::new));
        };
    }

    private static AppointmentSummary summary(Appointment appointment, PatientName patient) {
        return new AppointmentSummary(
                appointment.getId(),
                appointment.getPatientId(),
                new AppointmentPatient(patient.givenName(), patient.familyName(), patient.deactivated()),
                appointment.getPractitionerRoleId(),
                appointment.getLocationId(),
                appointment.getStartsAt(),
                appointment.getEndsAt(),
                appointment.getStatus(),
                appointment.getVisitType(),
                appointment.isSpecialCase(),
                appointment.getVersion());
    }

    private static AppointmentDetails details(Appointment appointment) {
        return new AppointmentDetails(
                appointment.getId(),
                appointment.getPatientId(),
                appointment.getPractitionerRoleId(),
                appointment.getLocationId(),
                appointment.getStartsAt(),
                appointment.getEndsAt(),
                appointment.getStatus(),
                appointment.getVisitType(),
                appointment.getReason(),
                appointment.getNotes(),
                specialCase(appointment),
                appointment.getVersion());
    }

    /** {@code null} for an ordinary appointment. The database keeps the three values together (V028). */
    static @Nullable SpecialCase specialCase(Appointment appointment) {
        String reason = appointment.getSpecialCaseReason();
        UUID markedBy = appointment.getSpecialCaseMarkedBy();
        Instant markedAt = appointment.getSpecialCaseMarkedAt();
        return reason == null || markedBy == null || markedAt == null
                ? null
                : new SpecialCase(reason, markedBy, markedAt);
    }
}
