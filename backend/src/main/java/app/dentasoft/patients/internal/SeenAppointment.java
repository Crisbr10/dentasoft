package app.dentasoft.patients.internal;

import java.util.UUID;

/** An appointment as the user saw it in the warning: any change since then has another version. */
public record SeenAppointment(UUID id, long version) {}
