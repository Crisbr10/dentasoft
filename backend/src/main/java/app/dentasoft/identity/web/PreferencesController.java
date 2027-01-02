package app.dentasoft.identity.web;

import app.dentasoft.identity.internal.UserPreferences;
import app.dentasoft.identity.internal.UserPreferences.PreferencesDetails;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in user's own preferences in the active clinic (M02-T10): what they chose and what applies. Every member
 * of the clinic has theirs, and nobody reaches anyone else's. Authorization lives in {@link UserPreferences}.
 */
@RestController
@RequestMapping(PreferencesController.PATH)
class PreferencesController {

    static final String PATH = "/api/v1/clinic/preferences";

    private final UserPreferences preferences;

    PreferencesController(UserPreferences preferences) {
        this.preferences = preferences;
    }

    @GetMapping
    PreferencesDetails preferences() {
        return preferences.ofCurrentUser();
    }

    @PutMapping
    PreferencesDetails updatePreferences(@Valid @RequestBody UpdatePreferencesRequest body) {
        return preferences.update(body.toData(), body.version());
    }

    /** Hides or shows again the list of the home page that helps to set up the clinic (M00-T29). */
    @PutMapping("/setup")
    PreferencesDetails hideSetup(@Valid @RequestBody SetupListRequest body) {
        return preferences.hideSetup(body.hidden());
    }
}
