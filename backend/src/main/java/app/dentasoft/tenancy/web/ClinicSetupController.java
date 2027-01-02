package app.dentasoft.tenancy.web;

import app.dentasoft.tenancy.internal.ClinicSetup;
import app.dentasoft.tenancy.internal.ClinicSetup.StepState;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the active clinic still needs before its first appointment (M00-T29), in a single request for the home page of
 * {@code ADMIN_CLINICA}. Authorization lives in {@link ClinicSetup}.
 */
@RestController
@RequestMapping(ClinicSetupController.PATH)
class ClinicSetupController {

    static final String PATH = "/api/v1/clinic/setup";

    private final ClinicSetup setup;

    ClinicSetupController(ClinicSetup setup) {
        this.setup = setup;
    }

    @GetMapping
    List<StepState> steps() {
        return setup.steps();
    }
}
