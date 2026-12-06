package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.patients.AdministrativeSex;
import es.crisbr.dentasoft.patients.internal.Patients.PatientData;
import es.crisbr.dentasoft.patients.persistence.NationalIds;
import es.crisbr.dentasoft.shared.NoControlCharacters;
import es.crisbr.dentasoft.shared.PersonNames;
import es.crisbr.dentasoft.shared.PhoneNumber;
import es.crisbr.dentasoft.shared.SpanishPersonalId;
import es.crisbr.dentasoft.shared.StrictEmail;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/**
 * A new patient of the active clinic. Text is stripped, and blank optional text becomes {@code null}; the document is
 * normalized (upper case, without spaces, dots or hyphens) before it is validated.
 *
 * @param birthDate never in the future, nor before {@link #EARLIEST_BIRTH_DATE}
 * @param sex {@code UNKNOWN} if missing
 * @param nationalId a DNI or NIE with its check letter
 * @param countryCode ISO 3166-1 alpha-2, in upper case
 * @param preferredLanguage ISO 639-1, in lower case; missing for the clinic's
 */
public record PatientRequest(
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
        @Nullable @Pattern(regexp = POSTAL_CODE) String postalCode,
        @Nullable @NoControlCharacters @Size(max = 100) String city,
        @Nullable @NoControlCharacters @Size(max = 100) String province,
        @Nullable @Pattern(regexp = COUNTRY_CODE) String countryCode,
        @Nullable @Pattern(regexp = LANGUAGE) String preferredLanguage) {

    /** The earliest date of birth accepted: an earlier one is a typing mistake. */
    static final LocalDate EARLIEST_BIRTH_DATE = LocalDate.of(1900, 1, 1);

    /** Letters, digits, spaces and hyphens: Spanish postal codes have five digits, other countries' do not. */
    static final String POSTAL_CODE = "[0-9A-Za-z][0-9A-Za-z -]{0,8}[0-9A-Za-z]";

    static final String COUNTRY_CODE = "[A-Z]{2}";

    static final String LANGUAGE = "[a-z]{2}";

    /** The zone where the date changes first (UTC+14): a date of birth later than its today is a future one anywhere. */
    private static final ZoneOffset EARLIEST_ZONE = ZoneOffset.ofHours(14);

    public PatientRequest {
        givenName = givenName == null ? null : givenName.strip();
        familyName = familyName == null ? null : familyName.strip();
        nationalId = NationalIds.normalizeOrNull(nationalId);
        phone = clean(phone);
        email = clean(email);
        addressLine = clean(addressLine);
        postalCode = clean(postalCode);
        city = clean(city);
        province = clean(province);
        countryCode = clean(countryCode);
        preferredLanguage = clean(preferredLanguage);
    }

    @AssertTrue(message = "{es.crisbr.dentasoft.patients.BirthDate.message}")
    boolean isBirthDatePlausible() {
        return plausibleBirthDate(birthDate);
    }

    PatientData toData() {
        return new PatientData(
                givenName,
                familyName,
                birthDate,
                sex == null ? AdministrativeSex.UNKNOWN : sex,
                nationalId,
                phone,
                email,
                addressLine,
                postalCode,
                city,
                province,
                countryCode,
                preferredLanguage);
    }

    /** {@code value} stripped; {@code null} if it is blank. */
    static @Nullable String clean(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** Not in the future in any time zone, and not before {@link #EARLIEST_BIRTH_DATE}; a missing date is valid. */
    static boolean plausibleBirthDate(@Nullable LocalDate birthDate) {
        return birthDate == null
                || (!birthDate.isBefore(EARLIEST_BIRTH_DATE) && !birthDate.isAfter(LocalDate.now(EARLIEST_ZONE)));
    }

    /** Never prints personal data, should a request end up in a log. */
    @Override
    public String toString() {
        return "PatientRequest[sex=" + sex + "]";
    }
}
