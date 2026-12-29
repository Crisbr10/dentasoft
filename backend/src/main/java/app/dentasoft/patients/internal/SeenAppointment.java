package app.dentasoft.patients.internal;

import app.dentasoft.patients.PatientAppointments.PendingAppointment;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** An appointment as the user saw it in the warning: any change since then has another version. */
public record SeenAppointment(UUID id, long version) {

    /** The appointments as they are now, to compare them with the ones the user saw. */
    static Set<SeenAppointment> of(Collection<PendingAppointment> appointments) {
        return appointments.stream()
                .map(appointment -> new SeenAppointment(appointment.id(), appointment.version()))
                .collect(Collectors.toSet());
    }
}
