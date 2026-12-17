package app.dentasoft.scheduling.internal;

import static app.dentasoft.scheduling.AppointmentStatus.ARRIVED;
import static app.dentasoft.scheduling.AppointmentStatus.CANCELLED;
import static app.dentasoft.scheduling.AppointmentStatus.CONFIRMED;
import static app.dentasoft.scheduling.AppointmentStatus.FULFILLED;
import static app.dentasoft.scheduling.AppointmentStatus.IN_PROGRESS;
import static app.dentasoft.scheduling.AppointmentStatus.NO_SHOW;
import static app.dentasoft.scheduling.AppointmentStatus.SCHEDULED;

import app.dentasoft.scheduling.AppointmentStatus;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

/** Which changes of status an appointment allows, and when (ADR 0038). */
final class AppointmentTransitions {

    private static final Map<AppointmentStatus, Set<AppointmentStatus>> ALLOWED = Map.of(
            SCHEDULED, Set.of(CONFIRMED, ARRIVED, NO_SHOW, CANCELLED),
            CONFIRMED, Set.of(ARRIVED, NO_SHOW, CANCELLED),
            ARRIVED, Set.of(IN_PROGRESS, CANCELLED),
            IN_PROGRESS, Set.of(FULFILLED),
            // The patient came late, or was marked as missing by mistake.
            NO_SHOW, Set.of(ARRIVED),
            FULFILLED, Set.of(),
            CANCELLED, Set.of());

    private static final Set<AppointmentStatus> MOVABLE = Set.of(SCHEDULED, CONFIRMED, ARRIVED);

    /** A missed one too: whoever comes late may need another room before going back to {@code ARRIVED}. */
    private static final Set<AppointmentStatus> ROOM_ASSIGNABLE =
            Set.of(SCHEDULED, CONFIRMED, ARRIVED, IN_PROGRESS, NO_SHOW);

    private AppointmentTransitions() {}

    static boolean allows(AppointmentStatus from, AppointmentStatus to) {
        return ALLOWED.get(from).contains(to);
    }

    /**
     * @param startsAt when the appointment starts
     * @param zone the clinic's time zone, in which the appointment's day is
     * @throws AppointmentException if the appointment cannot go from {@code from} to {@code to} at {@code now}
     */
    static void require(AppointmentStatus from, AppointmentStatus to, Instant startsAt, Instant now, ZoneId zone) {
        if (!allows(from, to)) {
            throw new AppointmentException(AppointmentProblem.INVALID_TRANSITION);
        }
        if (to == NO_SHOW && now.isBefore(startsAt)) {
            throw new AppointmentException(AppointmentProblem.NOT_STARTED);
        }
        if (from == NO_SHOW
                && !startsAt.atZone(zone).toLocalDate().equals(now.atZone(zone).toLocalDate())) {
            throw new AppointmentException(AppointmentProblem.ANOTHER_DAY);
        }
    }

    static void requireMovable(AppointmentStatus status) {
        if (!MOVABLE.contains(status)) {
            throw new AppointmentException(AppointmentProblem.NOT_MOVABLE);
        }
    }

    static void requireRoomAssignable(AppointmentStatus status) {
        if (!ROOM_ASSIGNABLE.contains(status)) {
            throw new AppointmentException(AppointmentProblem.NOT_MOVABLE);
        }
    }
}
