package app.dentasoft.scheduling;

import java.util.UUID;

/**
 * Something that happened to an appointment, published in the transaction that did it: a listener only receives it if
 * that transaction commits, and the event publication registry keeps it until the listener ends (V029, ADR 0038).
 *
 * <p>Identifiers only, never a time, a status nor any other data of the appointment: the registry stores events as JSON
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

    /** It was cancelled (CitaCancelada). */
    record AppointmentCancelled(UUID clinicId, UUID appointmentId) implements AppointmentEvent {}

    /** It ended (CitaFinalizada). */
    record AppointmentFulfilled(UUID clinicId, UUID appointmentId) implements AppointmentEvent {}
}
