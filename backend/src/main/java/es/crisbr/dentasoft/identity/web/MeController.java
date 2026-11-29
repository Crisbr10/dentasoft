package es.crisbr.dentasoft.identity.web;

import es.crisbr.dentasoft.identity.InterfaceLanguage;
import es.crisbr.dentasoft.identity.internal.MyClinics;
import es.crisbr.dentasoft.identity.internal.MyClinics.MyClinic;
import es.crisbr.dentasoft.identity.internal.MyClinics.MyInvitation;
import es.crisbr.dentasoft.identity.internal.UserAccounts;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in user as Dentasoft sees them: their clinics and their role in each (M02-T03), and the invitations they
 * have not accepted yet (M02-T05), and the interface language they chose (M02-T10). Nothing personal: the
 * frontend reads the name and email from the ID token. Any signed-in user may call it, also without clinics.
 */
@RestController
class MeController {

    static final String PATH = "/api/v1/me";

    private final MyClinics myClinics;
    private final UserAccounts accounts;

    MeController(MyClinics myClinics, UserAccounts accounts) {
        this.myClinics = myClinics;
        this.accounts = accounts;
    }

    /**
     * @param clinics the user's active memberships, sorted by clinic name; empty when they belong to none
     * @param invitations the invitations they have not accepted yet, sorted by clinic name
     * @param language the interface language they chose, in every clinic; {@code null} if they follow the clinic's,
     *     which {@code GET /api/v1/clinic/preferences} gives once a clinic is chosen
     */
    record MeResponse(
            List<MyClinic> clinics,
            List<MyInvitation> invitations,
            @Nullable InterfaceLanguage language) {}

    @GetMapping(PATH)
    MeResponse me() {
        return new MeResponse(
                myClinics.ofCurrentUser(),
                myClinics.invitationsOfCurrentUser(),
                accounts.languageOfCurrentUser().orElse(null));
    }

    /** Sets the user's interface language in every clinic, or clears it with {@code null}. */
    @PutMapping(PATH + "/language")
    ResponseEntity<Void> setLanguage(@Valid @RequestBody LanguageRequest body) {
        accounts.setLanguageOfCurrentUser(body.language());
        return ResponseEntity.noContent().build();
    }

    /**
     * Accepts an invitation: the clinic is the user's from the next request. 404 unless it is one of their pending
     * invitations.
     */
    @PostMapping(PATH + "/invitations/{id}/acceptance")
    ResponseEntity<Void> accept(@PathVariable UUID id) {
        myClinics.accept(id);
        return ResponseEntity.noContent().build();
    }
}
