package app.dentasoft.scheduling.internal;

import app.dentasoft.scheduling.AppointmentDetails.SpecialCase;
import app.dentasoft.scheduling.SpecialCaseMark;
import app.dentasoft.shared.Logging;
import app.dentasoft.shared.UserDirectory;
import app.dentasoft.shared.UserDirectory.UserProfile;
import app.dentasoft.shared.UserDirectoryUnavailableException;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The mark of a special case with the name of who gave it (M06-T05). Of a colleague only the name comes out, never the
 * email. Nothing here runs inside a transaction: {@link Appointments} ends its own before the user directory is called.
 *
 * <p>The roles are checked by {@link Appointments#markOf}, called before anything else, and on purpose not here: a
 * refusal at this door would never reach the audited read, which records it (ADR 0012).
 */
@Service
public class SpecialCaseMarks {

    private static final Logger log = LoggerFactory.getLogger(SpecialCaseMarks.class);

    private final Appointments appointments;
    private final UserDirectory users;

    SpecialCaseMarks(Appointments appointments, UserDirectory users) {
        this.appointments = appointments;
        this.users = users;
    }

    /** @throws AppointmentException if the active clinic has no such appointment, or it is an ordinary one */
    public SpecialCaseMark get(UUID appointmentId) {
        SpecialCase mark = appointments.markOf(appointmentId);
        return new SpecialCaseMark(mark.reason(), nameOf(mark.markedBy()), mark.markedAt());
    }

    private @Nullable String nameOf(UUID userId) {
        try {
            UserProfile profile = users.profiles(Set.of(userId)).get(userId);
            return profile == null ? null : profile.name();
        } catch (UserDirectoryUnavailableException unavailable) {
            log.warn(
                    "The user directory did not answer; the special case goes without a name",
                    Logging.redacted(unavailable));
            return null;
        }
    }
}
