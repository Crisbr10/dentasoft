package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.ConsentMethod;
import es.crisbr.dentasoft.patients.ContactChannel;
import es.crisbr.dentasoft.patients.ContactPurpose;
import es.crisbr.dentasoft.patients.internal.Consents.RevocationData;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A patient withdraws, or refuses, their consent to be contacted for a purpose on a channel.
 *
 * @param obtainedVia how the revocation was communicated
 * @param representativeContactId the guardian who revokes on the patient's behalf, if it is not the patient
 */
public record ConsentRevocationRequest(
        @NotNull ContactPurpose purpose,
        @NotNull ContactChannel channel,
        @NotNull ConsentMethod obtainedVia,
        @Nullable UUID representativeContactId) {

    RevocationData toData() {
        return new RevocationData(purpose, channel, obtainedVia, representativeContactId);
    }
}
