package app.dentasoft.identity.web;

import app.dentasoft.identity.AgendaColorBy;
import app.dentasoft.identity.internal.UserPreferences.PreferencesData;
import app.dentasoft.tenancy.AgendaView;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Everything the user chooses in the active clinic; a missing or {@code null} value goes back to the clinic's default.
 * The agenda view is one of {@link AgendaView}, and what its colours follow, of {@link AgendaColorBy}: any other value
 * is a 400. The practitioner and the room must be active
 * ones of the clinic (409 otherwise).
 *
 * @param version the version the client read, or {@code null} if nothing was saved yet; 409 if it is no longer current
 */
public record UpdatePreferencesRequest(
        @Nullable AgendaView agendaView,
        @Nullable AgendaColorBy agendaColorBy,
        @Nullable UUID defaultPractitionerId,
        @Nullable UUID defaultLocationId,
        @Nullable @PositiveOrZero Long version) {

    PreferencesData toData() {
        return new PreferencesData(agendaView, agendaColorBy, defaultPractitionerId, defaultLocationId);
    }
}
