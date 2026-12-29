package app.dentasoft.patients;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A patient's appointments that their deactivation has to deal with (M04-T10, ADR 0043). The module that has the
 * appointments implements it, because it already depends on this one, as {@link PatientAttendances}. Nothing here is
 * authorized nor audited: that is the caller's.
 */
public interface PatientAppointments {

    /** The appointments of the patient in the active clinic that ask for something, each list by start. */
    PendingAppointments pendingOf(UUID patientId);

    /**
     * The patients of the active clinic with appointments to come, the same ones as {@link
     * PendingAppointments#upcoming}, and how many each has. In use or deactivated: the caller knows which.
     */
    Map<UUID, Long> upcomingByPatient();

    /**
     * Locks the agenda of every practitioner and room of the patient's appointments to come, all in one call. In the
     * caller's transaction, once, and <em>before</em> locking the patient: giving or moving an appointment takes its
     * locks in that order too.
     */
    void lockAgendaOf(UUID patientId);

    /**
     * Cancels the appointments, with their history and events, in the caller's transaction. The caller has locked the
     * agenda and the patient, and has just read these with {@link #pendingOf}.
     *
     * @return whether it cancelled them all; if not, one has just changed, and the caller must roll back
     */
    boolean cancel(Collection<PendingAppointment> upcoming);

    /**
     * @param upcoming scheduled or confirmed, and not ended yet: the deactivation cancels them
     * @param underWay the patient is in the waiting room or being attended, whatever the day: they refuse the
     *     deactivation
     * @param unclosed scheduled or confirmed, and ended: nobody said whether the patient came. The deactivation leaves
     *     them alone, but they do not count as the patient's last care (ADR 0029)
     */
    record PendingAppointments(
            List<PendingAppointment> upcoming, List<PendingAppointment> underWay, List<PendingAppointment> unclosed) {}

    /** When one is, and nothing else about it. */
    record PendingAppointment(UUID id, long version, Instant startsAt, Instant endsAt) {}
}
