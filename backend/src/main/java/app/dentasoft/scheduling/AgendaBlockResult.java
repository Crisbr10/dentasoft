package app.dentasoft.scheduling;

import java.util.List;

/**
 * A block just created or changed, and the appointments it overlaps, which it does not cancel.
 *
 * @param affectedAppointments those that keep their slot (neither cancelled nor missed) and overlap the block, by start
 */
public record AgendaBlockResult(AgendaBlock block, List<BlockedAppointment> affectedAppointments) {}
