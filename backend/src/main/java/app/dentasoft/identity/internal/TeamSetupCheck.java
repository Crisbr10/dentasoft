package app.dentasoft.identity.internal;

import app.dentasoft.identity.persistence.ClinicMembershipRepository;
import app.dentasoft.shared.CurrentUser;
import app.dentasoft.tenancy.SetupCheck;
import app.dentasoft.tenancy.SetupStep;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link SetupStep#TEAM}: somebody besides the user has access to the clinic, or is invited: accepting is up to them. */
@Service
class TeamSetupCheck implements SetupCheck {

    private final ClinicMembershipRepository memberships;

    TeamSetupCheck(ClinicMembershipRepository memberships) {
        this.memberships = memberships;
    }

    @Override
    public SetupStep step() {
        return SetupStep.TEAM;
    }

    @Override
    @PreAuthorize(ADMIN)
    @Transactional(readOnly = true)
    public boolean done() {
        return memberships.existsByActiveTrueAndUserIdNot(CurrentUser.id().orElseThrow());
    }
}
