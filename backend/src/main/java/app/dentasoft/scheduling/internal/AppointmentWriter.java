package app.dentasoft.scheduling.internal;

import app.dentasoft.scheduling.persistence.Appointment;
import app.dentasoft.scheduling.persistence.AppointmentRepository;
import java.sql.SQLException;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes an appointment at once, so an overlap the database refuses (V027) becomes an {@link
 * AppointmentSlotTakenException} here instead of an unexpected error at the commit. Every write of an appointment goes
 * through it. Authorization belongs to the services that call it.
 */
@Component
class AppointmentWriter {

    private final AppointmentRepository appointments;

    AppointmentWriter(AppointmentRepository appointments) {
        this.appointments = appointments;
    }

    /** @throws AppointmentSlotTakenException if the practitioner or the room is busy; the transaction rolls back */
    @Transactional
    public Appointment save(Appointment appointment) {
        try {
            return appointments.saveAndFlush(appointment);
        } catch (DataAccessException refused) {
            if (isSlotTaken(refused)) {
                // Without the cause: the server's error carries the other appointment's values.
                throw new AppointmentSlotTakenException();
            }
            throw refused;
        }
    }

    /**
     * Whether PostgreSQL refused the write for an overlap. Read from the SQLSTATE and the constraint field of the
     * server's error, not from its message, which is in the server's language.
     *
     * <p>A deadlock counts too: two transactions that write overlapping appointments at the same moment may each find
     * the other's row and wait for it, and PostgreSQL then aborts one of them with a deadlock instead of the overlap.
     */
    static boolean isSlotTaken(Throwable refused) {
        for (Throwable cause = refused; cause != null; cause = cause.getCause()) {
            // A batched write reports the statement's own error as the next exception.
            for (Throwable error = cause; error instanceof SQLException sql; error = sql.getNextException()) {
                if (error instanceof PSQLException psql) {
                    if (PSQLState.DEADLOCK_DETECTED.getState().equals(psql.getSQLState())) {
                        return true;
                    }
                    if (PSQLState.EXCLUSION_VIOLATION.getState().equals(psql.getSQLState())) {
                        ServerErrorMessage server = psql.getServerErrorMessage();
                        return server != null
                                && server.getConstraint() != null
                                && Appointment.OVERLAP_CONSTRAINTS.contains(server.getConstraint());
                    }
                }
            }
        }
        return false;
    }
}
