package es.crisbr.dentasoft.patients.web;

import es.crisbr.dentasoft.tenancy.ClinicDirectory;
import es.crisbr.dentasoft.tenancy.TenantContext;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.time.ZoneId;
import org.jspecify.annotations.Nullable;

/**
 * A plausible date of birth: not after today in the active clinic's time zone, and not before 1900-01-01, which would
 * be a typing mistake. "Today" is the clinic's: a baby born just after midnight in Madrid is born today there, even
 * while it is still yesterday in UTC. {@code null} is valid.
 *
 * <p>The validator is built by Spring, which gives it {@link ClinicDirectory}: it only works where Spring validates,
 * as in the API's request bodies.
 */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = BirthDate.Validator.class)
@interface BirthDate {

    String message() default "{es.crisbr.dentasoft.patients.BirthDate.message}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<BirthDate, LocalDate> {

        /** The earliest date of birth accepted. */
        static final LocalDate EARLIEST = LocalDate.of(1900, 1, 1);

        /** The clinics' default zone (V001), for a request without an active clinic. */
        private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Madrid");

        private final ClinicDirectory clinics;

        Validator(ClinicDirectory clinics) {
            this.clinics = clinics;
        }

        @Override
        public boolean isValid(@Nullable LocalDate value, @Nullable ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            return !value.isBefore(EARLIEST) && !value.isAfter(LocalDate.now(zone()));
        }

        private ZoneId zone() {
            if (!TenantContext.isBound()) {
                return DEFAULT_ZONE;
            }
            return clinics.timeZone(TenantContext.current()).orElse(DEFAULT_ZONE);
        }
    }
}
