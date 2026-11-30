package io.github.lidtol.steambacklog.validation;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import io.github.lidtol.steambacklog.model.GameStatus;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Estado de un juego elegido a mano: uno de {@link GameStatus#VALUES}, o vacío (o null) para volver al deducido.
 * <p>
 * No es un {@code @Pattern} como {@link AppId} y {@link SteamId} porque la expresión tendría que repetir la lista de
 * estados, y entonces habría dos listas que mantener iguales. El validador mira la de {@link GameStatus}.
 */
@Documented
@Constraint(validatedBy = ValidStatus.Validator.class)
@Target({PARAMETER, FIELD, RECORD_COMPONENT})
@Retention(RUNTIME)
public @interface ValidStatus {

    String message() default
            "Estado no válido: tiene que ser sin_tocar, pendiente, jugando, pasado, abandonado o sin_final.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidStatus, String> {

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || value.isEmpty() || GameStatus.VALUES.contains(value);
        }
    }
}
