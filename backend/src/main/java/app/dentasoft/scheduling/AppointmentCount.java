package app.dentasoft.scheduling;

/** How many appointments of a period have this visit type and this status. No personal data. */
public record AppointmentCount(VisitType visitType, AppointmentStatus status, long count) {}
