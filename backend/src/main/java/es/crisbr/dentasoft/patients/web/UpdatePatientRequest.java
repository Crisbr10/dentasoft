package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.AdministrativeSex;
import es.crisbr.dentasoft.patients.internal.Patients.PatientData;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import es.crisbr.dentasoft.shared.PersonNames;
import es.crisbr.dentasoft.shared.PhoneNumber;
import es.crisbr.dentasoft.shared.SpanishPersonalId;
import es.crisbr.dentasoft.shared.StrictEmail;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The whole new administrative data of a patient, with the same rules as {@link PatientRequest}. The record number
 * never changes.
 *
 * @param version the version of the patient the client read; the change is refused with 409 if it is no longer current
 */
public record UpdatePatientRequest(
        @NotBlank
        @NoControlCharacters
        @Pattern(regexp = PersonNames.PATTERN, message = PersonNames.MESSAGE)
        @Size(max = 100)
        String givenName,

        @NotBlank
        @NoControlCharacters
        @Pattern(regexp = PersonNames.PATTERN, message = PersonNames.MESSAGE)
        @Size(max = 150)
        String familyName,

        @Nullable LocalDate birthDate,
        @Nullable AdministrativeSex sex,
        @Nullable @SpanishPersonalId String nationalId,
        @Nullable @PhoneNumber String phone,
        @Nullable @StrictEmail String email,
        @Nullable @NoControlCharacters @Size(max = 200) String addressLine,

        @Nullable @Pattern(regexp = PatientRequest.POSTAL_CODE)
        String postalCode,

        @Nullable @NoControlCharacters @Size(max = 100) String city,
        @Nullable @NoControlCharacters @Size(max = 100) String province,

        @Nullable @Pattern(regexp = PatientRequest.COUNTRY_CODE)
        String countryCode,

        @Nullable @Pattern(regexp = PatientRequest.LANGUAGE) String preferredLanguage,
        @NotNull @PositiveOrZero Long version) {

    public UpdatePatientRequest {
        PatientRequest normalized = new PatientRequest(
                givenName,
                familyName,
                birthDate,
                sex,
                nationalId,
                phone,
                email,
                addressLine,
                postalCode,
                city,
                province,
                countryCode,
                preferredLanguage);
        givenName = normalized.givenName();
        familyName = normalized.familyName();
        nationalId = normalized.nationalId();
        phone = normalized.phone();
        email = normalized.email();
        addressLine = normalized.addressLine();
        postalCode = normalized.postalCode();
        city = normalized.city();
        province = normalized.province();
        countryCode = normalized.countryCode();
        preferredLanguage = normalized.preferredLanguage();
    }

    @AssertTrue(message = "{es.crisbr.dentasoft.patients.BirthDate.message}")
    boolean isBirthDatePlausible() {
        return PatientRequest.plausibleBirthDate(birthDate);
    }

    PatientData toData() {
        return new PatientRequest(
                        givenName,
                        familyName,
                        birthDate,
                        sex,
                        nationalId,
                        phone,
                        email,
                        addressLine,
                        postalCode,
                        city,
                        province,
                        countryCode,
                        preferredLanguage)
                .toData();
    }

    /** Never prints personal data, should a request end up in a log. */
    @Override
    public String toString() {
        return "UpdatePatientRequest[sex=" + sex + ", version=" + version + "]";
    }
}
