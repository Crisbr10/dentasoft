package app.dentasoft.documents;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The clinic's logo as its screen shows it (M05-T06, ADR 0036).
 *
 * @param active the logo in use, clean: the one shown and put in PDFs; {@code null} if the clinic has none
 * @param attempt the status of a newer upload that is not in use: {@link ClinicLogoStatus#PENDING_SCAN} while it is
 *     checked, or why it was refused; {@code null} if there is none
 */
public record ClinicLogoState(
        @Nullable ActiveLogo active, @Nullable ClinicLogoStatus attempt) {

    /** The logo in use: its identifier and its size in pixels. */
    public record ActiveLogo(UUID id, int width, int height) {}
}
