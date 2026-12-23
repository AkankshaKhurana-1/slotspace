package dev.slotspace.dto.request;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/**
 * A password someone is choosing. BCrypt reads 72 bytes and no more, and the
 * encoder refuses anything longer, so the limit is in bytes: a letter outside
 * English can take up to four. A blank one is left to {@code @NotBlank}.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = NewPassword.Check.class)
public @interface NewPassword {

    int SHORTEST = 10;
    int MOST_BYTES = 72;

    String message() default "Use at least 10 characters";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};

    class Check implements ConstraintValidator<NewPassword, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null || value.isBlank()) {
                return true;
            }
            if (value.getBytes(StandardCharsets.UTF_8).length > MOST_BYTES) {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate("That is too long. Use 72 characters or fewer; "
                        + "letters outside English count as more than one").addConstraintViolation();
                return false;
            }
            return value.length() >= SHORTEST;
        }
    }
}
