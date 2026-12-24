package app.dentasoft.scheduling.internal;

import app.dentasoft.identity.ActivePractitioners;
import app.dentasoft.scheduling.ScheduleSlot;
import app.dentasoft.scheduling.persistence.PractitionerSchedule;
import app.dentasoft.scheduling.persistence.PractitionerScheduleRepository;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.tenancy.ClinicAgendaSettings;
import app.dentasoft.tenancy.ClinicAgendaSettings.OpeningSlot;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The practitioners' weekly schedules (M06-T03, ADR 0040). Whoever works with the agenda reads them; {@code
 * ADMIN_CLINICA} manages everyone's, and a dentist or hygienist their own ({@link AgendaAccess}). Reception manages the
 * blocks, not the schedules.
 *
 * <p>A slot lies inside one of the clinic's opening slots of its day; the database refuses two slots of a practitioner
 * and day that overlap while both are valid. Changing the opening hours later does not change the slots: the search
 * of free slots intersects both.
 */
@Service
@PreAuthorize(PractitionerSchedules.AGENDA)
public class PractitionerSchedules {

    /** Whoever works with the agenda: every role but {@code FACTURACION}, as {@link Appointments}. */
    static final String AGENDA = "hasAnyRole('ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION')";

    private static final Comparator<PractitionerSchedule> ORDER = Comparator.comparing(
                    PractitionerSchedule::getPractitionerRoleId)
            .thenComparing(PractitionerSchedule::getDayOfWeek)
            .thenComparing(PractitionerSchedule::getStartTime)
            .thenComparing(PractitionerSchedule::getValidFrom);

    private final PractitionerScheduleRepository schedules;
    private final ActivePractitioners practitioners;
    private final ClinicAgendaSettings clinic;

    PractitionerSchedules(
            PractitionerScheduleRepository schedules, ActivePractitioners practitioners, ClinicAgendaSettings clinic) {
        this.schedules = schedules;
        this.practitioners = practitioners;
        this.clinic = clinic;
    }

    /** The slots of one practitioner, or of all of them, by practitioner, day and time. */
    @Transactional(readOnly = true)
    public List<ScheduleSlot> list(@Nullable UUID practitionerRoleId) {
        List<PractitionerSchedule> found = practitionerRoleId == null
                ? schedules.findAll().stream().sorted(ORDER).toList()
                : schedules.findAllOfPractitioner(practitionerRoleId);
        return found.stream().map(PractitionerSchedules::slot).toList();
    }

    /**
     * @throws app.dentasoft.identity.PractitionerUnavailableException if the clinic has no active practitioner with
     *     that id
     * @throws AvailabilityException if the slot is not valid, lies outside the opening hours or overlaps another one
     */
    @PreAuthorize(
            AgendaAccess.ADMIN + " or (" + AgendaAccess.CLINICAL + " and @agendaAccess.isOwn(#practitionerRoleId))")
    @Transactional
    public ScheduleSlot add(UUID practitionerRoleId, DayOfWeek dayOfWeek, ScheduleTimes times) {
        practitioners.requireActive(practitionerRoleId);
        ScheduleTimes valid = validated(dayOfWeek, times);
        PractitionerSchedule schedule = new PractitionerSchedule(
                practitionerRoleId, dayOfWeek, valid.startTime(), valid.endTime(), valid.validFrom(), valid.validTo());
        return slot(save(schedule));
    }

    /**
     * Changes its times or validity; its practitioner and day never change.
     *
     * @throws AvailabilityException if it does not exist, changed since {@code version}, or the new slot is not valid,
     *     lies outside the opening hours or overlaps another one
     */
    @PreAuthorize(AgendaAccess.ADMIN + " or (" + AgendaAccess.CLINICAL + " and @agendaAccess.ownsSchedule(#id))")
    @Transactional
    public ScheduleSlot change(UUID id, ScheduleTimes times, long version) {
        PractitionerSchedule schedule = find(id, version);
        ScheduleTimes valid = validated(schedule.getDayOfWeek(), times);
        schedule.change(valid.startTime(), valid.endTime(), valid.validFrom(), valid.validTo());
        return slot(save(schedule));
    }

    /**
     * Takes it out of the schedule. The row stays (V031), so the audit log can point to it.
     *
     * @throws AvailabilityException if it does not exist or changed since {@code version}
     */
    @PreAuthorize(AgendaAccess.ADMIN + " or (" + AgendaAccess.CLINICAL + " and @agendaAccess.ownsSchedule(#id))")
    @Transactional
    public void remove(UUID id, long version) {
        PractitionerSchedule schedule = find(id, version);
        schedule.remove(CurrentUser.id().orElseThrow(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        save(schedule);
    }

    private PractitionerSchedule find(UUID id, long version) {
        PractitionerSchedule schedule = schedules
                .findById(id)
                .orElseThrow(() -> new AvailabilityException(AvailabilityProblem.SCHEDULE_NOT_FOUND));
        if (schedule.getVersion() == null || schedule.getVersion() != version) {
            throw new AvailabilityException(AvailabilityProblem.VERSION_CONFLICT);
        }
        return schedule;
    }

    /** Whole minutes, as the opening hours; inside one of the clinic's opening slots of the day. */
    private ScheduleTimes validated(DayOfWeek dayOfWeek, ScheduleTimes times) {
        LocalTime start = times.startTime().truncatedTo(ChronoUnit.MINUTES);
        LocalTime end = times.endTime().truncatedTo(ChronoUnit.MINUTES);
        if (!start.isBefore(end) || (times.validTo() != null && times.validTo().isBefore(times.validFrom()))) {
            throw new AvailabilityException(AvailabilityProblem.INVALID_SCHEDULE);
        }
        List<OpeningSlot> opening = clinic.current().openingHours();
        boolean inside = opening.stream()
                .anyMatch(slot -> slot.dayOfWeek() == dayOfWeek
                        && !slot.openingTime().isAfter(start)
                        && !slot.closingTime().isBefore(end));
        if (!inside) {
            throw new AvailabilityException(AvailabilityProblem.OUTSIDE_OPENING_HOURS);
        }
        return new ScheduleTimes(start, end, times.validFrom(), times.validTo());
    }

    private PractitionerSchedule save(PractitionerSchedule schedule) {
        try {
            return schedules.saveAndFlush(schedule);
        } catch (OptimisticLockingFailureException concurrentChange) {
            throw new AvailabilityException(AvailabilityProblem.VERSION_CONFLICT);
        } catch (DataAccessException refused) {
            if (isOverlap(refused)) {
                // Without the cause: the server's error carries the other slot's values.
                throw new AvailabilityException(AvailabilityProblem.SCHEDULE_OVERLAP);
            }
            throw refused;
        }
    }

    /** Read from the SQLSTATE and the constraint field of the server's error, as {@code AppointmentWriter} does. */
    private static boolean isOverlap(Throwable refused) {
        for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
            for (Throwable error = cause; error instanceof SQLException sql; error = sql.getNextException()) {
                if (error instanceof PSQLException psql
                        && PSQLState.EXCLUSION_VIOLATION.getState().equals(psql.getSQLState())) {
                    ServerErrorMessage server = psql.getServerErrorMessage();
                    if (server != null && PractitionerSchedule.OVERLAP_CONSTRAINT.equals(server.getConstraint())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static ScheduleSlot slot(PractitionerSchedule schedule) {
        return new ScheduleSlot(
                schedule.getId(),
                schedule.getPractitionerRoleId(),
                schedule.getDayOfWeek(),
                schedule.getStartTime(),
                schedule.getEndTime(),
                schedule.getValidFrom(),
                schedule.getValidTo(),
                schedule.getVersion());
    }

    /**
     * The times and validity of a slot; already checked for presence by the web layer.
     *
     * @param endTime not included
     * @param validTo the last day, included; {@code null} with no end
     */
    public record ScheduleTimes(
            LocalTime startTime,
            LocalTime endTime,
            LocalDate validFrom,
            @Nullable LocalDate validTo) {}
}
