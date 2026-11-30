package io.github.lidtol.steambacklog.model;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Arrays;
import java.util.Optional;

/**
 * Estado de un juego en el backlog. Dentro del servidor es un enum: el compilador avisa de un estado mal escrito
 * y los {@code switch} saben cuáles hay.
 * <p>
 * Hacia fuera sigue siendo el texto de siempre ({@link #value()}): es lo que sale en el JSON ({@code @JsonValue}) y
 * lo que se guarda en game_status.status ({@link Column}). Así no hace falta migración ni tocar el frontend, y lo que
 * ya estaba guardado (en la base de datos o en el localStorage del navegador) se sigue entendiendo. No se usa
 * {@code @Enumerated(STRING)} porque guardaría el nombre de la constante ("SIN_TOCAR") en vez de "sin_tocar".
 */
public enum Status {

    SIN_TOCAR("sin_tocar"),
    PENDIENTE("pendiente"),
    JUGANDO("jugando"),
    PASADO("pasado"),
    ABANDONADO("abandonado"),
    SIN_FINAL("sin_final");

    private final String value;

    Status(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    /**
     * El estado con ese texto, o vacío si no es ninguno. Para lo que llega de fuera (el cuerpo de una petición, lo que
     * suba el navegador), que puede traer un estado inventado o de una versión antigua.
     */
    public static Optional<Status> from(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst();
    }

    /** Guarda el estado en la columna con su texto de siempre. */
    @Converter
    public static class Column implements AttributeConverter<Status, String> {

        @Override
        public String convertToDatabaseColumn(Status status) {
            return status == null ? null : status.value;
        }

        @Override
        public Status convertToEntityAttribute(String value) {
            if (value == null) return null;
            return from(value).orElseThrow(() -> new IllegalStateException("Estado desconocido en la base de datos: " + value));
        }
    }
}
