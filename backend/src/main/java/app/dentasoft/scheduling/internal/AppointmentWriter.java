package app.dentasoft.scheduling.internal;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.patients.PatientsInUse;
import app.dentasoft.scheduling.AppointmentEvent;
import app.dentasoft.scheduling.AppointmentStatus;
import app.dentasoft.scheduling.CancellationOrigin;
import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import app.dentasoft.scheduling.persistence.AppointmentStatusChange;
import app.dentasoft.scheduling.persistence.AppointmentStatusChangeRepository;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.tenancy.ActiveLocations;
import app.dentasoft.tenancy.ClinicDirectory;
import app.dentasoft.tenancy.TenantContext;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every write of an appointment (ADR 0038): nothing else creates or changes one, and {@code AppointmentWritesTests}
 * checks it. Each change leaves its row in the history of statuses and its event, in the same transaction.
 * Authorization belongs to {@link Appointments}, which calls it.
 *
 * <p>An appointment that takes or keeps a slot never overlaps another in its room, and only overlaps another of its
 * practitioner if it is marked as a special case. The database refuses two unmarked ones by itself (V028), but ignores
 * the marked ones: the check that an unmarked one does not overlap a marked one is here, under {@link AgendaLocks}.
 */
@Component
class AppointmentWriter {

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Madrid");

    /** The id of no appointment: a new one has none yet. */
    private static final UUID NONE = new UUID(0, 0);

    private final AppointmentRepository appointments;
    private final AppointmentStatusChangeRepository history;
    private final AgendaLocks locks;
    private final BookingFingerprints fingerprints;
    private final PatientsInUse patients;
    private final ActivePractitioners practitioners;
    private final ActiveLocations rooms;
    private final ClinicDirectory clinics;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher events;

    AppointmentWriter(
            AppointmentRepository appointments,
            AppointmentStatusChangeRepository history,
            AgendaLocks locks,
            BookingFingerprints fingerprints,
            PatientsInUse patients,
            ActivePractitioners practitioners,
            ActiveLocations rooms,
            ClinicDirectory clinics,
            EntityManager entityManager,
            ApplicationEventPublisher events) {
        this.appointments = appointments;
        this.history = history;
        this.locks = locks;
        this.fingerprints = fingerprints;
        this.patients = patients;
        this.practitioners = practitioners;
        this.rooms = rooms;
        this.clinics = clinics;
        this.entityManager = entityManager;
        this.events = events;
    }

    /**
     * What a request for a new appointment gives.
     *
     * @param repeated whether an earlier request with the same key gave it, so this one wrote nothing
     */
    record Given(Appointment appointment, boolean repeated) {}

    /**
     * Gives a patient in use an appointment with an active practitioner, in an active room or without one. If a
     * request with the same key and content already gave one, it is that one, as it is now, and nothing else is
     * checked: whatever it was given with may have been deactivated since, and its slot is taken by itself.
     *
     * @param idempotencyKey names the request: the same one again is a repetition (ADR 0042)
     */
    @Transactional
    public Given book(UUID idempotencyKey, Booking booking) {
        Slot slot = booking.slot();
        locks.lock(List.of(slot.practitionerRoleId()), present(slot.locationId()), List.of(idempotencyKey));
        String fingerprint = fingerprints.of(booking);
        // After the lock: of two requests at once, the second one sees what the first one gave.
        Optional<Appointment> earlier = appointments.findByIdempotencyKey(idempotencyKey);
        if (earlier.isPresent()) {
            if (!fingerprint.equals(earlier.get().getIdempotencyFingerprint())) {
                throw new AppointmentException(AppointmentProblem.IDEMPOTENCY_KEY_REUSED);
            }
            return new Given(earlier.get(), true);
        }
        patients.requireHeld(booking.patientId());
        practitioners.requireActive(slot.practitionerRoleId());
        if (slot.locationId() != null) {
            rooms.requireActive(slot.locationId());
        }
        requireFree(NONE, slot, slot.specialCaseReason() != null);
        Appointment appointment = new Appointment(
                booking.patientId(),
                slot.practitionerRoleId(),
                slot.locationId(),
                slot.startsAt(),
                slot.endsAt(),
                booking.visitType(),
                booking.reason(),
                booking.notes());
        appointment.givenBy(idempotencyKey, fingerprint);
        markIfAsked(appointment, slot.specialCaseReason());
        Appointment saved = write(appointment);
        history.save(new AppointmentStatusChange(saved.getId(), null, saved.getStatus()));
        events.publishEvent(new AppointmentEvent.AppointmentCreated(TenantContext.current(), saved.getId()));
        return new Given(saved, false);
    }

    /**
     * Gives the appointment another time, practitioner or room. If its time or its practitioner changes, it is no
     * longer a special case unless {@code slot} has a reason again; if only its room changes, it still is. A practitioner
     * or a room that does not change may be inactive.
     */
    @Transactional
    public Appointment move(UUID id, long version, Slot slot) {
        Appointment appointment = find(id, version);
        AppointmentTransitions.requireMovable(appointment.getStatus());
        lockBeforeAndAfter(appointment, version, slot);
        requirePatientInUse(appointment);
        boolean anotherPractitioner = !appointment.getPractitionerRoleId().equals(slot.practitionerRoleId());
        boolean moved = anotherPractitioner
                || !appointment.getStartsAt().equals(slot.startsAt())
                || !appointment.getEndsAt().equals(slot.endsAt());
        if (anotherPractitioner) {
            practitioners.requireActive(slot.practitionerRoleId());
        }
        requireActiveIfAnother(appointment, slot.locationId());
        boolean staysSpecial = appointment.isSpecialCase() && !moved;
        // With the same practitioner and time, whatever it overlaps was already allowed.
        requireFree(id, slot, !moved || slot.specialCaseReason() != null);

        appointment.moveTo(slot.practitionerRoleId(), slot.startsAt(), slot.endsAt());
        appointment.assignLocation(slot.locationId());
        if (!staysSpecial) {
            appointment.clearSpecialCase();
        }
        markIfAsked(appointment, slot.specialCaseReason());
        Appointment saved = write(appointment);
        if (moved) {
            events.publishEvent(new AppointmentEvent.AppointmentMoved(TenantContext.current(), id));
        }
        return saved;
    }

    /** Gives the appointment a room, another one or none; it stays a special case if it was. */
    @Transactional
    public Appointment assignRoom(UUID id, long version, @Nullable UUID locationId) {
        Appointment appointment = find(id, version);
        AppointmentTransitions.requireRoomAssignable(appointment.getStatus());
        Slot slot = slotOf(appointment, locationId);
        lockBeforeAndAfter(appointment, version, slot);
        requireActiveIfAnother(appointment, locationId);
        // A missed one keeps no slot: its room is checked when it arrives.
        if (appointment.getStatus() != AppointmentStatus.NO_SHOW) {
            requireRoomFree(id, slot);
        }
        appointment.assignLocation(locationId);
        return write(appointment);
    }

    /**
     * Changes the status. A missed appointment freed its slot, so going back to {@code ARRIVED} checks it again.
     *
     * @param specialCaseReason marks it as a special case, only when it changes to {@code ARRIVED}
     */
    @Transactional
    public Appointment changeStatus(UUID id, long version, AppointmentStatus to, @Nullable String specialCaseReason) {
        if (specialCaseReason != null && to != AppointmentStatus.ARRIVED) {
            throw new AppointmentException(AppointmentProblem.SPECIAL_CASE_NOT_APPLICABLE);
        }
        Appointment appointment = find(id, version);
        AppointmentStatus from = appointment.getStatus();
        ZoneId zone = clinics.timeZone(TenantContext.current()).orElse(DEFAULT_ZONE);
        AppointmentTransitions.require(from, to, appointment.getStartsAt(), Instant.now(), zone);
        if (from == AppointmentStatus.NO_SHOW) {
            Slot slot = slotOf(appointment, appointment.getLocationId());
            lockBeforeAndAfter(appointment, version, slot);
            requirePatientInUse(appointment);
            requireFree(id, slot, appointment.isSpecialCase() || specialCaseReason != null);
        }
        if (to == AppointmentStatus.CANCELLED) {
            // No mark is lost here: a reason with anything but ARRIVED was refused above.
            return cancel(appointment, CancellationOrigin.AGENDA);
        }
        appointment.setStatus(to);
        markIfAsked(appointment, specialCaseReason);
        Appointment saved = write(appointment);
        history.save(new AppointmentStatusChange(id, from, to));
        if (to == AppointmentStatus.FULFILLED) {
            events.publishEvent(new AppointmentEvent.AppointmentFulfilled(TenantContext.current(), id));
        }
        return saved;
    }

    /**
     * Cancels an appointment to come because its patient is being deactivated, or already is and an administrator
     * cancels what was left from their record, in the caller's transaction (ADR 0043). The caller holds the agenda and the patient, and has checked that it is still to come.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelForDeactivation(UUID id, long version) {
        Appointment appointment = find(id, version);
        if (!AppointmentTransitions.allows(appointment.getStatus(), AppointmentStatus.CANCELLED)) {
            throw new AppointmentException(AppointmentProblem.INVALID_TRANSITION);
        }
        cancel(appointment, CancellationOrigin.PATIENT_DEACTIVATION);
    }

    private Appointment cancel(Appointment appointment, CancellationOrigin origin) {
        AppointmentStatus from = appointment.getStatus();
        appointment.setStatus(AppointmentStatus.CANCELLED);
        Appointment saved = write(appointment);
        history.save(AppointmentStatusChange.cancellation(saved.getId(), from, origin));
        events.publishEvent(new AppointmentEvent.AppointmentCancelled(TenantContext.current(), saved.getId(), origin));
        return saved;
    }

    /**
     * Holds the appointment's patient until the transaction ends, so that nobody deactivates them meanwhile: always
     * after the agenda, as every writer does. Only this patient, and without waiting for whoever edits their record.
     */
    private void requirePatientInUse(Appointment appointment) {
        if (!patients.hold(appointment.getPatientId())) {
            throw new AppointmentException(AppointmentProblem.PATIENT_DEACTIVATED);
        }
    }

    private Appointment find(UUID id, long version) {
        Appointment appointment =
                appointments.findById(id).orElseThrow(() -> new AppointmentException(AppointmentProblem.NOT_FOUND));
        requireVersion(appointment, version);
        return appointment;
    }

    private static void requireVersion(Appointment appointment, long version) {
        if (appointment.getVersion() != version) {
            throw new AppointmentException(AppointmentProblem.VERSION_CONFLICT);
        }
    }

    /** Then reads the appointment again: while this waited for the locks, someone else may have changed it. */
    private void lockBeforeAndAfter(Appointment appointment, long version, Slot after) {
        locks.lock(
                List.of(appointment.getPractitionerRoleId(), after.practitionerRoleId()),
                present(appointment.getLocationId(), after.locationId()));
        entityManager.refresh(appointment);
        requireVersion(appointment, version);
    }

    private static List<UUID> present(@Nullable UUID... ids) {
        return Stream.of(ids).filter(Objects::nonNull).toList();
    }

    private void requireActiveIfAnother(Appointment appointment, @Nullable UUID locationId) {
        if (locationId != null && !locationId.equals(appointment.getLocationId())) {
            rooms.requireActive(locationId);
        }
    }

    /** The room first: marking the appointment as a special case would not solve it. */
    private void requireFree(UUID id, Slot slot, boolean specialCase) {
        requireRoomFree(id, slot);
        if (!specialCase
                && appointments.existsActiveWithPractitioner(
                        slot.practitionerRoleId(), slot.startsAt(), slot.endsAt(), id)) {
            throw new AppointmentException(AppointmentProblem.PRACTITIONER_BUSY);
        }
    }

    private void requireRoomFree(UUID id, Slot slot) {
        if (slot.locationId() != null
                && appointments.existsActiveInRoom(slot.locationId(), slot.startsAt(), slot.endsAt(), id)) {
            throw new AppointmentException(AppointmentProblem.ROOM_BUSY);
        }
    }

    private static void markIfAsked(Appointment appointment, @Nullable String specialCaseReason) {
        if (specialCaseReason != null) {
            UUID user = CurrentUser.id().orElseThrow(() -> new IllegalStateException("No signed-in user"));
            appointment.markSpecialCase(specialCaseReason, user, Instant.now().truncatedTo(ChronoUnit.MICROS));
        }
    }

    private static Slot slotOf(Appointment appointment, @Nullable UUID locationId) {
        return new Slot(
                appointment.getPractitionerRoleId(),
                locationId,
                appointment.getStartsAt(),
                appointment.getEndsAt(),
                null);
    }

    /** Writes at once, so what the database refuses becomes a 409 here instead of an unexpected error at the commit. */
    private Appointment write(Appointment appointment) {
        try {
            return appointments.saveAndFlush(appointment);
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new AppointmentException(AppointmentProblem.VERSION_CONFLICT);
        } catch (DataAccessException refused) {
            AppointmentProblem problem = refusal(refused).orElseThrow(() -> refused);
            // Without the cause: the server's error carries the other appointment's values.
            throw new AppointmentException(problem);
        }
    }

    /**
     * Which overlap PostgreSQL refused the write for, or whether its key was already used, if it was one of these. The
     * checks above find them first: this is for a row written without the locks, and for the key of an appointment
     * they cannot see, of a blocked patient (M04-T08). Read from the SQLSTATE and the constraint field of the server's error, not from its
     * message, which is in the server's language. Any other error is not an overlap, a deadlock included: the locks are
     * always taken in the same order, so one here would be a defect and not a busy slot.
     */
    static Optional<AppointmentProblem> refusal(Throwable refused) {
        for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
            // A batched write reports the statement's own error as the next exception.
            for (Throwable error = cause; error instanceof SQLException sql; error = sql.getNextException()) {
                if (error instanceof PSQLException psql) {
                    ServerErrorMessage server = psql.getServerErrorMessage();
                    AppointmentProblem problem =
                            problemOf(psql.getSQLState(), server == null ? null : server.getConstraint());
                    if (problem != null) {
                        return Optional.of(problem);
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static @Nullable AppointmentProblem problemOf(@Nullable String state, @Nullable String constraint) {
        if (PSQLState.EXCLUSION_VIOLATION.getState().equals(state)) {
            if (Appointment.ROOM_OVERLAP.equals(constraint)) {
                return AppointmentProblem.ROOM_BUSY;
            }
            if (Appointment.PRACTITIONER_OVERLAP.equals(constraint)) {
                return AppointmentProblem.PRACTITIONER_BUSY;
            }
        }
        return PSQLState.UNIQUE_VIOLATION.getState().equals(state)
                        && Appointment.IDEMPOTENCY_KEY_UNIQUE.equals(constraint)
                ? AppointmentProblem.IDEMPOTENCY_KEY_REUSED
                : null;
    }
}
