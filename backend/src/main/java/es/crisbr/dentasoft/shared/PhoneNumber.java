package es.crisbr.dentasoft.shared;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A telephone number as people write it: digits with spaces, dots, hyphens or brackets between them, and an optional
 * {@code +} in front. It must have from 9 digits (a Spanish number without its prefix) to 17 (the 15 of an
 * international number with {@code 00} in front), and at most 20 characters. {@code null} is valid: that is for
 * {@code @NotBlank}.
 */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = PhoneNumber.Validator.class)
public @interface PhoneNumber {

    String message() default "{es.crisbr.dentasoft.shared.PhoneNumber.message}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<PhoneNumber, String> {

        static final int MAX_LENGTH = 20;
        static final int MIN_DIGITS = 9;
        static final int MAX_DIGITS = 17;

        /** An optional prefix ({@code +34}, {@code (+34)} or {@code (34)}), then digits and separators. */
        private static final Pattern FORMAT = Pattern.compile("(\\(\\+?[0-9]{1,4}\\) ?|\\+)?[0-9(]([0-9 .()-]*[0-9])?");

        @Override
        public boolean isValid(@Nullable String value, @Nullable ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            if (value.length() > MAX_LENGTH || !FORMAT.matcher(value).matches()) {
                return false;
            }
            long digits = value.chars().filter(c -> c >= '0' && c <= '9').count();
            return digits >= MIN_DIGITS && digits <= MAX_DIGITS;
        }
    }
}
