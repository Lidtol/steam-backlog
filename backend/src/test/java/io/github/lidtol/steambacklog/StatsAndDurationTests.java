package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.controller.DurationController;
import io.github.lidtol.steambacklog.controller.StateController;
import io.github.lidtol.steambacklog.controller.StatsController;
import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.dto.CountsBody;
import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.dto.StatsResponse;
import io.github.lidtol.steambacklog.dto.StatusBody;
import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import java.time.LocalDate;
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
        api.games(MEOW); // 18 juegos
        EnrichmentWait.untilDone(enrichment, MEOW); // las horas por etiqueta necesitan las etiquetas
        stats.saveToday(MEOW, new CountsBody(Map.of("pasado", 3, "pendiente", 10, "sin_tocar", 5)));
        stats.saveToday(MEOW, new CountsBody(Map.of("pasado", 4, "pendiente", 9, "sin_tocar", 5))); // la sustituye

        StatsResponse s = stats.stats(MEOW);
        assertThat(s.totals().games()).isEqualTo(18);
        assertThat(s.totals().played()).isPositive().isLessThan(18);
        assertThat(s.history()).hasSize(1);
        StatsResponse.Day today = s.history().getFirst();
        assertThat(today.date()).isEqualTo(LocalDate.now());
        assertThat(today.counts()).containsEntry("pasado", 4).containsEntry("jugando", 0);
        assertThat(today.hours()).isEqualTo(s.totals().hours());

        assertThat(s.hoursByTag()).isNotEmpty().noneMatch(t -> t.tag().equals("Indie"));
        assertThat(s.hoursByTag().getFirst().hours()).isGreaterThanOrEqualTo(s.hoursByTag().getLast().hours());
        assertThat(s.lastPlayedByYear().stream().mapToInt(StatsResponse.YearCount::games).sum())
                .isEqualTo((int) s.totals().played());
    }

    @Test
    void rechazaFotosQueNoCuadran() {
        api.games(MEOW);
        assertThatThrownBy(() -> stats.saveToday(MEOW, new CountsBody(Map.of("pasado", 500))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> stats.saveToday(MEOW, new CountsBody(Map.of("regular", 1))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(400));
        assertThatThrownBy(() -> stats.saveToday(MEOW, new CountsBody(Map.of("pasado", -1))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(400));
    }

    @Test
    void estimaLaDuracionConLosDemasPerfiles() {
        for (String id : new String[] {MEOW, PIXEL, COZY, METROID}) api.games(id);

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
