package io.github.lidtol.steambacklog.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Guarda un {@link Status} en la columna con su texto de siempre ("sin_tocar"...), así que no hace falta migración.
 * <p>
 * Va en una clase aparte y no dentro del enum para que {@link Status} no dependa de JPA: lo usan los algoritmos de
 * recommend/, que no saben nada de la base de datos.
 */
@Converter
public class StatusConverter implements AttributeConverter<Status, String> {

    @Override
    public String convertToDatabaseColumn(Status status) {
        return status == null ? null : status.value();
    }

    @Override
    public Status convertToEntityAttribute(String value) {
        if (value == null) return null;
        return Status.from(value)
                .orElseThrow(() -> new IllegalStateException("Estado desconocido en la base de datos: " + value));
    }
}
