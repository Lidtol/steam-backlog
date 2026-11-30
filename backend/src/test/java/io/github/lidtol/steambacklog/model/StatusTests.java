package io.github.lidtol.steambacklog.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Los estados son un enum en el código, pero hacia fuera (JSON, columna game_status.status, localStorage del
 * navegador) siguen siendo el mismo texto de siempre: el frontend y los datos guardados no notan el cambio.
 */
class StatusTests {

    private static final List<String> TEXTS =
            List.of("sin_tocar", "pendiente", "jugando", "pasado", "abandonado", "sin_final");

    @Test
    void cadaEstadoTieneSuTextoDeSiempre() {
        assertThat(Arrays.stream(Status.values()).map(Status::value)).containsExactlyElementsOf(TEXTS);
        for (Status s : Status.values()) assertThat(Status.from(s.value())).contains(s);
    }

    @Test
    void unTextoQueNoEsUnEstadoNoSeConvierte() {
        for (String text : new String[] {null, "", "regular", "PASADO", "Pasado"}) {
            assertThat(Status.from(text)).as(text).isEmpty();
        }
    }

    @Test
    void enJsonSaleComoTexto() {
        JsonMapper json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(Status.SIN_TOCAR)).isEqualTo("\"sin_tocar\"");
        assertThat(json.readValue("\"pasado\"", Status.class)).isEqualTo(Status.PASADO);
    }

    @Test
    void enLaBaseDeDatosSeGuardaComoTexto() {
        StatusConverter column = new StatusConverter();
        for (Status s : Status.values()) {
            assertThat(column.convertToDatabaseColumn(s)).isEqualTo(s.value());
            assertThat(column.convertToEntityAttribute(s.value())).isEqualTo(s);
        }
    }
}
