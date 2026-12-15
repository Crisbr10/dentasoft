package app.dentasoft.documents.internal;

import app.dentasoft.documents.ClinicLogoState;
import app.dentasoft.documents.ClinicLogoStatus;
import app.dentasoft.documents.persistence.ClinicLogo;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The state of the clinic's logo from its rows (M05-T06): at most the active one and a newer attempt. */
final class LogoStates {

    private LogoStates() {}

    /** @param logos the clinic's logos, newest first */
    static ClinicLogoState of(List<ClinicLogo> logos) {
        ClinicLogoState.ActiveLogo active = null;
        ClinicLogoStatus attempt = null;
        for (ClinicLogo logo : logos) {
            if (logo.getStatus() == ClinicLogoStatus.CLEAN) {
                if (active == null) {
                    active = new ClinicLogoState.ActiveLogo(logo.getId(), logo.getWidth(), logo.getHeight());
                }
            } else if (active == null && attempt == null) {
                attempt = logo.getStatus();
            }
        }
        return new ClinicLogoState(active, attempt);
    }

    static @Nullable ClinicLogo active(List<ClinicLogo> logos) {
        return logos.stream()
                .filter(logo -> logo.getStatus() == ClinicLogoStatus.CLEAN)
                .findFirst()
                .orElse(null);
    }
}
