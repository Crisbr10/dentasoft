package es.crisbr.dentasoft.platform.web;

import es.crisbr.dentasoft.platform.internal.FirstAdminInvitations.NewAdministrator;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import es.crisbr.dentasoft.shared.PersonNames;
import es.crisbr.dentasoft.shared.StrictEmail;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The first administrator of a clinic, as the platform administrator types them (M02-T11). They are always {@code
 * ADMIN_CLINICA}.
 *
 * @param additionalRoles {@code ODONTOLOGO} or {@code HIGIENISTA} too, for the dentist or hygienist who owns the clinic
 *     (M02-T13); none if absent
 */
record AdminInvitationRequest(
        @NotBlank @StrictEmail String email,

        @NotBlank
        @NoControlCharacters
        @Pattern(regexp = PersonNames.PATTERN, message = PersonNames.MESSAGE)
        @Size(max = 100)
        String firstName,

        @NotBlank
        @NoControlCharacters
        @Pattern(regexp = PersonNames.PATTERN, message = PersonNames.MESSAGE)
        @Size(max = 100)
        String lastName,

        @Nullable Set<@NotNull AdditionalAdminRole> additionalRoles) {

    NewAdministrator toNewAdministrator() {
        return new NewAdministrator(
                email.toLowerCase(Locale.ROOT),
                firstName.strip(),
                lastName.strip(),
                additionalRoles == null
                        ? Set.of()
                        : additionalRoles.stream()
                                .map(AdditionalAdminRole::clinicRole)
                                .collect(Collectors.toUnmodifiableSet()));
    }

    /** Never prints the email or the name, should a request end up in a log. */
    @Override
    public String toString() {
        return "AdminInvitationRequest[…]";
    }
}
