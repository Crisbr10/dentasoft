package app.dentasoft.patients.web;

import app.dentasoft.patients.PatientDeactivationReason;
import app.dentasoft.patients.internal.SeenAppointment;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Deactivates a patient: nothing is deleted, and an administrator can reactivate them.
 *
 * @param reason one of a closed list: there is no free text, which could hold health data
 * @param appointments the appointments to come that the user was warned of, which the deactivation cancels; without
 *     them, none was seen
 */
public record PatientDeactivationRequest(
        @NotNull PatientDeactivationReason reason, @Nullable List<@NotNull @Valid WarnedAppointment> appointments) {

    Set<SeenAppointment> seen() {
        return appointments == null
                ? Set.of()
                : appointments.stream()
                        .map(appointment -> new SeenAppointment(appointment.id(), appointment.version()))
                        .collect(Collectors.toSet());
    }

    /** @param version the one in the warning */
    public record WarnedAppointment(
            @NotNull UUID id, @NotNull Long version) {}
}
