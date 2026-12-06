package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.Consents;
import es.crisbr.dentasoft.patients.internal.Consents.ConsentTextDetails;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The active clinic's legal texts for consents (M04-T04, ADR 0028): published versions never change. The screen to
 * manage them comes with M04-T07. Only {@code ADMIN_CLINICA} publishes; the roles that grant consents read them.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(ConsentTextsController.PATH)
class ConsentTextsController {

    static final String PATH = "/api/v1/clinic/consent-texts";

    private final Consents consents;

    ConsentTextsController(Consents consents) {
        this.consents = consents;
    }

    /** Every version of every text: by purpose and language, newest first. */
    @GetMapping
    List<ConsentTextDetails> listConsentTexts() {
        return consents.listTexts();
    }

    /** Publishes the next version of the text for its purpose and language. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ConsentTextDetails publishConsentText(@Valid @RequestBody ConsentTextRequest body) {
        return consents.publishText(body.purpose(), body.language(), body.body());
    }
}
