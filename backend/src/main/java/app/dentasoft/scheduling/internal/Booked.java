package app.dentasoft.scheduling.internal;

import app.dentasoft.scheduling.AppointmentDetails;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a request for a new appointment ended in.
 *
 * @param id the appointment, new or the one an earlier request with the same key gave
 * @param created the new appointment; {@code null} for a repeated request, whose appointment is read with {@link
 *     Appointments#get}, which records the read: others may have written in it since
 */
public record Booked(UUID id, @Nullable AppointmentDetails created) {}
