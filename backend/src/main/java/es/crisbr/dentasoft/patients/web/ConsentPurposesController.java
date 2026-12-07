package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.internal.ConsentPurposes;
import es.crisbr.dentasoft.patients.internal.ConsentPurposes.PurposeDetails;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The consent purposes the active clinic offers (M04-T07, ADR 0031): the closed list of {@code ContactPurpose}, each
 * one offered or not. Only {@code ADMIN_CLINICA} reads and changes them.
 *
 * <p>The method names are the operation ids of the OpenAPI document.
 */
@RestController
@RequestMapping(ConsentPurposesController.PATH)
class ConsentPurposesController {

    static final String PATH = "/api/v1/clinic/consent-purposes";

    private final ConsentPurposes purposes;

    ConsentPurposesController(ConsentPurposes purposes) {
        this.purposes = purposes;
    }

    /** Every purpose and whether the clinic offers it. */
    @GetMapping
    List<PurposeDetails> listConsentPurposes() {
        return purposes.list();
    }

    /** Offers, or stops offering, one purpose; returns every purpose afterwards. */
    @PutMapping
    List<PurposeDetails> chooseConsentPurpose(@Valid @RequestBody ConsentPurposeRequest body) {
        return purposes.choose(body.purpose(), body.offered());
    }
}
