package app.dentasoft.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.BatchUpdateException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * How {@link AppointmentWriter} tells an overlap from any other refused write. The server's error is built here as
 * PostgreSQL sends it: fields of one letter (S severity, C SQLSTATE, M message, n constraint), each ended by U+0000.
 */
class AppointmentWriterUnitTests {

    @ParameterizedTest
    @CsvSource({
        "appointment_practitioner_overlap_excl, PRACTITIONER_BUSY",
        "appointment_location_overlap_excl, ROOM_BUSY"
    })
    void tellsWhichOverlapAlsoInABatchedWrite(String constraint, AppointmentProblem problem) {
        PSQLException error = serverError("23P01", constraint);
        BatchUpdateException batch = new BatchUpdateException("Batch entry 0 was aborted", "23P01", new int[0]);
        batch.setNextException(error);

        assertThat(AppointmentWriter.overlap(translated(error))).contains(problem);
        assertThat(AppointmentWriter.overlap(translated(batch))).contains(problem);
    }

    /** The locks are always taken in the same order: a deadlock would be a defect, never a busy slot. */
    @Test
    void aDeadlockIsNotAnOverlap() {
        PSQLException deadlock = new PSQLException(new ServerErrorMessage("SERROR\0C40P01\0Mdeadlock detected\0"));

        assertThat(AppointmentWriter.overlap(translated(deadlock))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "23P01, another_table_excl",
        "23514, appointment_practitioner_overlap_excl",
        "23503, appointment_patient_fkey",
        "23514, appointment_duration_check"
    })
    void anyOtherRefusedWriteIsNotAnOverlap(String sqlState, String constraint) {
        assertThat(AppointmentWriter.overlap(translated(serverError(sqlState, constraint))))
                .isEmpty();
    }

    private static PSQLException serverError(String sqlState, String constraint) {
        return new PSQLException(new ServerErrorMessage("SERROR\0C" + sqlState + "\0Mrefused\0n" + constraint + "\0"));
    }

    private static DataIntegrityViolationException translated(SQLException error) {
        return new DataIntegrityViolationException("could not execute statement", error);
    }
}
