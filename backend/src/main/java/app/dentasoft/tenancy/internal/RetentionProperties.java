package app.dentasoft.tenancy.internal;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The platform's minimum retention period of patient records (M04-T05, ADR 0029).
 *
 * @param minimumYears years a clinic keeps a patient's records after their last care, at least ({@code
 *     DENTASOFT_PATIENTS_RETENTION_MINIMUM_YEARS}). 15 by default, and the application does not start below that: the
 *     whole record for 15 years, as the most demanding regional laws ask, and the least the database accepts to block
 *     a patient (V030, ADR 0039). Nor above 100, the most a clinic may set
 */
@Validated
@ConfigurationProperties("dentasoft.patients.retention")
record RetentionProperties(
        @DefaultValue("15") @Min(RetentionProperties.FLOOR_YEARS) @Max(RetentionProperties.MAXIMUM_YEARS)
        int minimumYears) {

    /**
     * The least the platform may set. Ley 41/2002 (art. 17) asks for 5 years from the discharge of each care process,
     * but some regional laws ask for 15, and V030 never blocks a patient with less (ADR 0039).
     */
    static final int FLOOR_YEARS = 15;

    /** The most a clinic may set, as the column allows (V021). */
    static final int MAXIMUM_YEARS = 100;

    /** The period of a clinic that set {@code clinicYears}, or none: never below the minimum. */
    int effectiveYears(@Nullable Integer clinicYears) {
        return clinicYears == null ? minimumYears : Math.max(clinicYears, minimumYears);
    }
}
