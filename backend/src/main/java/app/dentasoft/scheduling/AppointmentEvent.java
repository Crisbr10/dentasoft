package app.dentasoft.scheduling;

import java.util.UUID;

/**
 * Something that happened to an appointment, published in the transaction that did it: a listener only receives it if
 * that transaction commits, and the event publication registry keeps it until the listener ends (V029, ADR 0038).
 *
 * <p>Identifiers only, and a closed code for where a cancellation came from (ADR 0043), never a time, a status nor any other data of the appointment: the registry stores events as JSON
 * in a table without Row Level Security. A listener reads what it needs in the event's clinic, with {@code
 * ClinicTransactions}. {@code AppointmentEventsTests} checks it.
 */
public sealed interface AppointmentEvent {

    UUID clinicId();

    UUID appointmentId();

    /** It was given (CitaCreada). */
    record AppointmentCreated(UUID clinicId, UUID appointmentId) implements AppointmentEvent {}

    /**
     * It has another time or practitioner (CitaMovida). Another room alone is not a move: nothing changes for the
     * patient.
     */
    record AppointmentMoved(UUID clinicId, UUID appointmentId) implements AppointmentEvent {}

    /**
     * It was cancelled (CitaCancelada), from where {@code origin} says. That is not enough to write to its patient: a
     * deactivated one may have had it cancelled in the agenda, and only {@code ContactConsents.check} tells (ADR 0043).
     */
    record AppointmentCancelled(UUID clinicId, UUID appointmentId, CancellationOrigin origin)
            implements AppointmentEvent {}

    /** It ended (CitaFinalizada). */
    record AppointmentFulfilled(UUID clinicId, UUID appointmentId) implements AppointmentEvent {}
}
