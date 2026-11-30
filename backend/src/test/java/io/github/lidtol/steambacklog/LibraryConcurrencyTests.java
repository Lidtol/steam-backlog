package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.service.LibraryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Varias descargas del mismo perfil a la vez (por ejemplo, dos pestañas, o la biblioteca de un amigo que se refresca
 * mientras alguien la consulta). Las carreras no salen siempre, así que cada caso se repite en bucle.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class LibraryConcurrencyTests {

    static final int THREADS = 8;
    static final int ROUNDS = 20;

    /** Amigo de meowtester con juegos en el Steam falso; aquí solo se vuelve a descargar, no se borra. */
    private static final String WITH_GAMES = "76561198000000007";
    /** Prefijo de perfiles que no existen en el Steam falso (responde sin juegos) y que no usa ningún otro test. */
    private static final String NEW_PREFIX = "765611980000006";

    @Autowired
    LibraryService library;

    @Autowired
    ProfileRepository profiles;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void borrarPerfilesNuevos() {
        jdbc.update("delete from profile where steamid like ?", NEW_PREFIX + "%");
    }

    @Test
    void descargasSimultaneasDeUnPerfilNuevo() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String steamid = NEW_PREFIX + "%02d".formatted(round);
            assertThat(Concurrently.run(THREADS, () -> library.download(steamid, false))).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from profile where steamid = ?", Integer.class, steamid))
                    .isEqualTo(1);
        }
    }

    @Test
    void descargasSimultaneasDeUnPerfilConJuegos() throws Exception {
        int games = library.download(WITH_GAMES, false).orElseThrow().size();
        for (int round = 0; round < ROUNDS; round++) {
            assertThat(Concurrently.run(THREADS, () -> library.download(WITH_GAMES, false))).isEmpty();
            // ni juegos repetidos ni perdidos: cada descarga sustituye entera a la anterior
            assertThat(jdbc.queryForObject("select count(*) from owned_game where steamid = ?", Integer.class,
                    WITH_GAMES)).isEqualTo(games);
        }
    }

    @Test
    void ensureEsIdempotenteAunqueCoincidan() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String steamid = NEW_PREFIX + "%02d".formatted(50 + round);
            // en una transacción, como lo llaman los servicios
            assertThat(Concurrently.run(THREADS, () -> {
                tx.executeWithoutResult(s -> profiles.ensure(steamid));
                return null;
            })).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from profile where steamid = ?", Integer.class, steamid))
                    .isEqualTo(1);
        }
    }
}
