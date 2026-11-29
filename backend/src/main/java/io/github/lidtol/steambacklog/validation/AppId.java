package io.github.lidtol.steambacklog.validation;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Identificador de un juego de Steam: un número positivo. Llega como texto en la URL: así uno mal escrito ("abc",
 * "-1") da este mensaje en vez del genérico de «tiene que ser un número». Como mucho 10 dígitos, que caben en un long.
 */
@Documented
@Pattern(regexp = "\\d{1,10}")
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({PARAMETER, FIELD, RECORD_COMPONENT})
@Retention(RUNTIME)
public @interface AppId {

    String message() default "appid no válido: debe ser numérico.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
