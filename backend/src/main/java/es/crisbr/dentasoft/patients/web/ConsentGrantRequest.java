package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.ConsentMethod;
import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.patients.internal.Consents.GrantData;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A patient agrees to be contacted for a purpose on a channel.
 *
 * @param obtainedVia how the consent was given
 * @param consentTextId the version of the clinic's legal text for the purpose that the patient accepted
 * @param representativeContactId the guardian who consents on the patient's behalf; required under 14
 */
public record ConsentGrantRequest(
        @NotNull ContactPurpose purpose,
        @NotNull ContactChannel channel,
        @NotNull ConsentMethod obtainedVia,
        @NotNull UUID consentTextId,
        @Nullable UUID representativeContactId) {

    GrantData toData() {
        return new GrantData(purpose, channel, obtainedVia, consentTextId, representativeContactId);
    }
}
