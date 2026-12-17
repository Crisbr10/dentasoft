package app.dentasoft.scheduling;

/**
 * Where an appointment is, as FHIR {@code Appointment.status}. {@link #NO_SHOW} and {@link #CANCELLED} free their slot;
 * every other status keeps the practitioner and the room busy (V027).
 */
public enum AppointmentStatus {
    /** Programada. */
    SCHEDULED,
    /** Confirmada. */
    CONFIRMED,
    /** En sala: the patient is in the waiting room. */
    ARRIVED,
    /** En curso. */
    IN_PROGRESS,
    /** Finalizada. */
    FULFILLED,
    /** No presentada. */
    NO_SHOW,
    /** Cancelada. */
    CANCELLED
}
