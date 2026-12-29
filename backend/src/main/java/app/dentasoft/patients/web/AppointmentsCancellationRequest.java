package app.dentasoft.patients.web;

import app.dentasoft.patients.internal.SeenAppointment;
import app.dentasoft.patients.web.PatientDeactivationRequest.WarnedAppointment;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Cancels the appointments to come of a deactivated patient.
 *
 * @param appointments the ones the user was shown: if they are no longer exactly these, none is cancelled
 */
public record AppointmentsCancellationRequest(@NotNull List<@NotNull @Valid WarnedAppointment> appointments) {

    Set<SeenAppointment> seen() {
        return appointments.stream()
                .map(appointment -> new SeenAppointment(appointment.id(), appointment.version()))
                .collect(Collectors.toSet());
    }
}
