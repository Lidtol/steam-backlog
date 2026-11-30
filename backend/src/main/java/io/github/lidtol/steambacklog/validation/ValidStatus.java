package io.github.lidtol.steambacklog.validation;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import io.github.lidtol.steambacklog.model.Status;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.util.Arrays;
import java.util.List;

/**
 * Estado de un juego elegido a mano: el texto de uno de los {@link Status}, o vacío (o null) para volver al deducido.
 * Llega como texto y no como {@link Status} para que uno inventado dé este mensaje y no el genérico de «JSON no válido».
 * <p>
 * No es un {@code @Pattern} como {@link AppId} y {@link SteamId} porque la expresión tendría que repetir la lista de
 * estados, y entonces habría dos listas que mantener iguales. Por lo mismo, el mensaje con los estados válidos no se
 * escribe en {@link #message()}: lo arma el validador a partir del enum, así un estado nuevo se acepta y se nombra
 * sin tocar nada aquí.
 */
@Documented
@Constraint(validatedBy = ValidStatus.Validator.class)
@Target({PARAMETER, FIELD, RECORD_COMPONENT})
@Retention(RUNTIME)
public @interface ValidStatus {

    /** No llega a verse: el validador lo cambia por el que genera con los estados del enum ({@link Validator#MESSAGE}). */
    String message() default "Estado no válido.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidStatus, String> {

        /** «Estado no válido: tiene que ser sin_tocar, pendiente, … o sin_final.», con los estados del enum. */
        static final String MESSAGE = message();

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null || value.isEmpty() || Status.from(value).isPresent()) return true;
            // Se sustituye el mensaje de la anotación por el generado. Los estados no llevan { } ni $, así que no hay
            // nada que el intérprete de plantillas de Bean Validation pueda confundir con una expresión.
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(MESSAGE).addConstraintViolation();
            return false;
        }

        private static String message() {
            List<String> values = Arrays.stream(Status.values()).map(Status::value).toList();
            String list = String.join(", ", values.subList(0, values.size() - 1)) + " o " + values.getLast();
            return "Estado no válido: tiene que ser " + list + ".";
        }
    }
}
