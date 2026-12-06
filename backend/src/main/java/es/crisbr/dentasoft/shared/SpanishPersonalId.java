package es.crisbr.dentasoft.shared;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.Nullable;

/**
 * The identity document of a person, with a valid format and check letter: a DNI ({@code 12345678Z}) or a NIE
 * ({@code X1234567L}). A CIF is not accepted: it identifies a company, not a person. The value is already normalized:
 * in upper case, without spaces, dots or hyphens. {@code null} is valid: that is for {@code @NotBlank}.
 *
 * <p>Like {@link SpanishTaxId}, the validator does not normalize: a request normalizes its value first, in its
 * constructor, so the value that is validated is the one that is stored.
 */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = SpanishPersonalId.Validator.class)
public @interface SpanishPersonalId {

    String message() default "{es.crisbr.dentasoft.shared.SpanishPersonalId.message}";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<SpanishPersonalId, String> {

        @Override
        public boolean isValid(@Nullable String value, @Nullable ConstraintValidatorContext context) {
            return value == null || SpanishTaxId.Validator.validPersonalId(value);
        }
    }
}
