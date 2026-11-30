package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

import io.github.lidtol.steambacklog.repository.LibrarySnapshotRepository;
import io.github.lidtol.steambacklog.service.LibraryService;
import io.github.lidtol.steambacklog.service.StatsService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Dos pestañas guardan la foto del día a la vez. Con hilos de verdad saldría solo a veces; aquí se fuerza siempre:
 * el repositorio dice que aún no hay foto aunque ya la haya, como le pasa a la pestaña que llega segunda.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class SnapshotRaceTests {

    private static final String COOP = "76561198000000003";

    @MockitoSpyBean
    LibrarySnapshotRepository snapshots;

    @Autowired
    StatsService stats;

    @Autowired
    LibraryService library;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void siOtraPestanaYaGuardoLaFotoDeHoyNoHayError() {
        library.download(COOP, true);
        stats.saveToday(COOP);

        // la segunda no ve la primera y la intenta insertar: choca con uk_library_snapshot
        doReturn(Optional.empty()).when(snapshots).findBySteamidAndTakenOn(any(), any());
        assertThatCode(() -> stats.saveToday(COOP)).doesNotThrowAnyException();

        assertThat(jdbc.queryForObject("select count(*) from library_snapshot where steamid = ? and taken_on = current_date",
                Integer.class, COOP)).isEqualTo(1);
    }
}
