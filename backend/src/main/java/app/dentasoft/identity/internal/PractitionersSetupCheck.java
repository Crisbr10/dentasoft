package app.dentasoft.identity.internal;

import app.dentasoft.identity.persistence.PractitionerRoleRepository;
import app.dentasoft.identity.persistence.PractitionerRoleStatus;
import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link SetupStep#PRACTITIONERS}: the clinic has an active practitioner. */
@Service
class PractitionersSetupCheck implements SetupCheck {

    private final PractitionerRoleRepository practitioners;

    PractitionersSetupCheck(PractitionerRoleRepository practitioners) {
        this.practitioners = practitioners;
    }

    @Override
    public SetupStep step() {
        return SetupStep.PRACTITIONERS;
    }

    @Override
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public boolean done() {
        return practitioners.existsByStatus(PractitionerRoleStatus.ACTIVE);
    }
}
