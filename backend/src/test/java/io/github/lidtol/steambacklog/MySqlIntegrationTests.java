package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.service.LibraryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Lo mismo que usa la app de verdad: MySQL 8 en Docker (Testcontainers). Comprueba que las migraciones de Flyway
 * funcionan en MySQL, que Hibernate acepta el esquema resultante y que las consultas propias (JPQL con joins y
 * agregados) van bien en MySQL y no solo en H2. Steam sigue siendo el falso. Si no hay Docker, se salta.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class MySqlIntegrationTests {

    @Container
    @ServiceConnection // sustituye a la base de datos H2 del perfil offline
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    private static final String MEOW = "76561198000000001";
    private static final String PIXEL = "76561198000000006";
    private static final String METROID = "76561198000000008";

    @Autowired
    EnrichmentService enrichment;

    @Autowired
    LibraryService libraries;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private static UsernamePasswordAuthenticationToken as(String steamid) {
        return UsernamePasswordAuthenticationToken.authenticated(steamid, null, List.of());
    }

    @Test
    void lasMigracionesSeAplicanEnMySql() {
        List<String> versions = jdbc.queryForList(
                "select version from flyway_schema_history where success = 1 order by installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12");
        assertThat(jdbc.queryForObject("select database()", String.class)).isEqualTo(MYSQL.getDatabaseName());

        // V5 y V8: las tablas con datos de un perfil apuntan a profile y se borran con él
        List<String> fks = jdbc.queryForList("""
                select table_name from information_schema.referential_constraints
                where constraint_schema = database() and referenced_table_name = 'profile' and delete_rule = 'CASCADE'
                order by table_name""", String.class);
        assertThat(fks).containsExactly("achievement_progress", "challenge", "duel", "endless_dismissed",
                "game_feedback", "game_status", "library_snapshot", "owned_game");

        // V7: la cola del enriquecimiento vive en la tabla game
        List<String> columns = jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = database() and table_name = 'game' and column_name like 'enrich%'
                order by column_name""", String.class);
        assertThat(columns).containsExactly("enrich_attempts", "enrich_error", "enrich_next_at", "enrich_priority",
                "enrich_state", "enriched_at");

        // V10: el último inicio de sesión, que separa a los usuarios de los perfiles de terceros
        assertThat(jdbc.queryForObject("""
                select count(*) from information_schema.columns
                where table_schema = database() and table_name = 'profile' and column_name = 'last_login_at'""",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void flujoCompletoContraMySql() throws Exception {
        for (String id : new String[] {MEOW, PIXEL, METROID}) {
            mvc.perform(get("/api/games").param("steamid", id)).andExpect(status().isOk());
        }
        assertThat(jdbc.queryForObject("select count(*) from owned_game where steamid = ? and last_played > 0",
                Integer.class, MEOW)).isPositive();

        for (String id : new String[] {PIXEL, METROID}) {
            mvc.perform(put("/api/status").param("appid", "504230").with(authentication(as(id))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"pasado\"}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/api/durations").param("steamid", MEOW))
                .andExpect(jsonPath("$['504230'].hours").value(26.0))
                .andExpect(jsonPath("$['504230'].source").value("pasados"));

        // dos veces el mismo duelo: la restricción única (V2) y el servicio lo dejan en una fila (201 y luego 200)
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/duels").with(authentication(as(MEOW))).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"a\":620,\"b\":413150,\"winner\":620}"))
                    .andExpect(status().is(i == 0 ? 201 : 200));
        }
        assertThat(jdbc.queryForObject("select count(*) from duel where steamid = ?", Integer.class, MEOW)).isEqualTo(1);

        // la foto la cuenta el servidor: Hades y Stardew Valley salen pasados por sus logros (V8)
        EnrichmentWait.untilDone(enrichment, MEOW);
        mvc.perform(put("/api/stats/today").with(authentication(as(MEOW))).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/stats").with(authentication(as(MEOW))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.games").value(18))
                .andExpect(jsonPath("$.history[0].counts.pasado").value(2));

        mvc.perform(get("/api/recommendations/backlog").param("short", "true").with(authentication(as(MEOW))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].appid").exists());
    }

    /**
     * Lo mismo que {@link LibraryConcurrencyTests}, pero en MySQL, que bloquea distinto que H2 (bloqueos de huecos en
     * los índices, interbloqueos que H2 no tiene): las descargas simultáneas del mismo perfil no pueden fallar ni con
     * un perfil nuevo ni con uno que ya tiene juegos.
     */
    @Test
    void descargasSimultaneasDelMismoPerfilEnMySql() throws Exception {
        String withGames = "76561198000000007";
        int games = libraries.download(withGames, false).orElseThrow().size();
        for (int round = 0; round < LibraryConcurrencyTests.ROUNDS; round++) {
            String fresh = "765611980000007%02d".formatted(round);
            assertThat(Concurrently.run(LibraryConcurrencyTests.THREADS, () -> libraries.download(fresh, false)))
                    .isEmpty();
            assertThat(Concurrently.run(LibraryConcurrencyTests.THREADS, () -> libraries.download(withGames, false)))
                    .isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from profile where steamid = ?", Integer.class, fresh))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from owned_game where steamid = ?", Integer.class,
                    withGames)).isEqualTo(games);
        }
    }
}
