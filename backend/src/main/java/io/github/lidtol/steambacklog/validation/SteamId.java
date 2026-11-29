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
 * SteamID64: 17 dígitos. Es un {@code @Pattern} con nombre propio para no repetir la expresión ni el mensaje en cada
 * endpoint. {@code @ReportAsSingleViolation} hace que el error sea este mensaje y no el genérico de {@code @Pattern}.
 */
@Documented
@Pattern(regexp = SteamId.REGEXP)
@ReportAsSingleViolation
@Constraint(validatedBy = {})
@Target({PARAMETER, FIELD, RECORD_COMPONENT})
@Retention(RUNTIME)
public @interface SteamId {

    String REGEXP = "\\d{17}";

    String message() default "steamid no válido: deben ser 17 dígitos.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
