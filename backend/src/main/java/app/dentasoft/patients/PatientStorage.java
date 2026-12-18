package app.dentasoft.patients;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * What destroying a patient does in the object storage (M04-T08, ADR 0039): their documents go, and a record of the
 * destruction stays. The documents module implements it, because it already depends on this one, as {@link
 * PatientAttendances} is implemented by the scheduling module.
 *
 * <p>Both methods work in the active clinic, which no argument can change, and fail with an unchecked exception that
 * names what failed and never holds the content nor any credential.
 */
public interface PatientStorage {

    /**
     * Deletes every object the active clinic holds of the patient, under {@code {clinic}/patients/{patient}/}, every
     * version of it if the storage keeps versions, and nothing outside that prefix. Having nothing to delete is not an
     * error, so a destruction that failed later can be repeated. Not authorized.
     */
    void deleteAllOf(UUID patientId);

    /**
     * Stores the record of a destruction at {@code {clinic}/erasures/{erasure}.json}, encrypted at rest and without
     * personal data. A restore of the database never touches it: it is what lets the destruction be applied again to a
     * restored copy ({@code infra/staging/reaplicar-destrucciones.sh}). Storing the same destruction again replaces it.
     * Not authorized.
     */
    void storeDestruction(Destruction destruction);

    /**
     * Withdraws the record of a destruction that did not happen, because its transaction rolled back: every version of
     * {@code {clinic}/erasures/{erasure}.json} goes, so a reapplication after a restore never applies it, and nothing
     * else. Having nothing to withdraw is not an error. Not authorized.
     */
    void withdrawDestruction(UUID erasureId);

    /**
     * What stays of a destroyed patient: identifiers, dates and who confirmed each phase, never personal data. The
     * clinic is the active one.
     */
    record Destruction(
            UUID erasureId,
            UUID patientId,
            String legalBasis,
            LocalDate lastCareDate,
            int retentionYears,
            LocalDate eligibleFrom,
            Instant blockedAt,
            UUID blockedBy,
            int blockingMonths,
            Instant destroyedAt,
            UUID destroyedBy) {}
}
