package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.controller.DurationController;
import io.github.lidtol.steambacklog.controller.StateController;
import io.github.lidtol.steambacklog.controller.StatsController;
import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.dto.StatsResponse;
import io.github.lidtol.steambacklog.dto.StatusBody;
import io.github.lidtol.steambacklog.exception.ConflictException;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Historial, estadísticas y duración estimada, con el Steam falso y la base de datos en memoria. */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class StatsAndDurationTests {

    private static final String MEOW = "76561198000000001";
    private static final String PIXEL = "76561198000000006";
    private static final String COZY = "76561198000000007";
    private static final String METROID = "76561198000000008";
    private static final long HADES = 1145360, CELESTE = 504230, UNPACKING = 1135690;

    @Autowired
    SteamController api;

    @Autowired
    StatsController stats;

    @Autowired
    StateController state;

    @Autowired
    DurationController durations;

    @Autowired
    EnrichmentService enrichment;

    @Test
    void guardaUnaFotoAlDiaYCalculaEstadisticas() {
        api.games(MEOW, MEOW); // 18 juegos
        EnrichmentWait.untilDone(enrichment, MEOW); // las horas por etiqueta necesitan las etiquetas
        stats.saveToday(MEOW);
        state.setStatus(MEOW, String.valueOf(UNPACKING), new StatusBody("abandonado"));
        stats.saveToday(MEOW); // la sustituye

        StatsResponse s = stats.stats(MEOW);
        assertThat(s.totals().games()).isEqualTo(18);
        assertThat(s.totals().played()).isPositive().isLessThan(18);
        assertThat(s.history()).hasSize(1);
        StatsResponse.Day today = s.history().getFirst();
        assertThat(today.date()).isEqualTo(LocalDate.now());
        // los números los cuenta el servidor con la biblioteca guardada
        assertThat(today.counts().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(18);
        assertThat(today.counts().get("abandonado")).isPositive();
        assertThat(today.counts().get("pasado")).isPositive(); // Hades y Stardew, por logros
        assertThat(today.hours()).isEqualTo(s.totals().hours());

        assertThat(s.hoursByTag()).isNotEmpty().noneMatch(t -> t.tag().equals("Indie"));
        assertThat(s.hoursByTag().getFirst().hours()).isGreaterThanOrEqualTo(s.hoursByTag().getLast().hours());
        assertThat(s.lastPlayedByYear().stream().mapToInt(StatsResponse.YearCount::games).sum())
                .isEqualTo((int) s.totals().played());
    }

    /**
     * El perfil de gustos: las etiquetas que más pesan, de más a menos y relativas a la primera. Abandonar el juego al
     * que más horas le has echado (Stardew Valley) le quita su etiqueta más propia; volver a dejarlo como estaba la
     * devuelve.
     */
    @Test
    void elPerfilDeGustosCambiaAlAbandonarUnJuego() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);
        List<StatsResponse.TasteTag> before = stats.stats(MEOW).taste();
        assertThat(before).hasSizeBetween(1, 8);
        assertThat(before.getFirst().weight()).isEqualTo(1.0);
        assertThat(before).isSortedAccordingTo((a, b) -> Double.compare(b.weight(), a.weight()));
        assertThat(before).allSatisfy(t -> assertThat(t.weight()).isPositive().isLessThanOrEqualTo(1.0));
        assertThat(before).extracting(StatsResponse.TasteTag::tag).contains("Farming Sim");

        try {
            state.setStatus(MEOW, "413150", new StatusBody("abandonado"));
            assertThat(stats.stats(MEOW).taste()).extracting(StatsResponse.TasteTag::tag).doesNotContain("Farming Sim");
        } finally {
            state.setStatus(MEOW, "413150", new StatusBody(""));
        }
        assertThat(stats.stats(MEOW).taste()).isEqualTo(before);
    }

    @Test
    void sinBibliotecaGuardadaNoHayFoto() {
        assertThatThrownBy(() -> stats.saveToday("76561198000000098"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void estimaLaDuracionConLosDemasPerfiles() {
        for (String id : new String[] {MEOW, PIXEL, COZY, METROID}) api.games(id, id);

        Map<Long, DurationDto> before = durations.durations(MEOW);
        // Hades: nadie lo ha marcado como pasado → mediana de quien lo ha jugado (120, 140 y 20 h)
        assertThat(before.get(HADES)).isEqualTo(new DurationDto(120, 3, "jugadores"));
        // Unpacking: solo dos perfiles lo han jugado, no basta
        assertThat(before).doesNotContainKey(UNPACKING);

        // Celeste: dos perfiles lo marcan como pasado (12 y 40 h) → mediana de esos dos
        state.setStatus(PIXEL, String.valueOf(CELESTE), new StatusBody("pasado"));
        state.setStatus(METROID, String.valueOf(CELESTE), new StatusBody("pasado"));
        assertThat(durations.durations(MEOW).get(CELESTE)).isEqualTo(new DurationDto(26, 2, "pasados"));
    }
}
