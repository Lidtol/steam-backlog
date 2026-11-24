package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.service.LibraryService;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Volver a descargar una biblioteca: se sustituye si Steam da juegos y se conserva si no da ninguno. */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class LibraryDownloadTests {

    private static final String MEOW = "76561198000000001";
    /** No existe en el Steam falso: responde sin juegos, igual que un perfil privado o un fallo de Steam. */
    private static final String SIN_RESPUESTA = "76561198000000095";

    @Autowired
    LibraryService library;

    @Autowired
    OwnedGameRepository owned;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void borrarPerfilDePrueba() {
        jdbc.update("delete from profile where steamid = ?", SIN_RESPUESTA); // con sus juegos (en cascada)
    }

    @Test
    void siSteamNoDaJuegosSeConservaLaBibliotecaGuardada() {
        Instant antes = Instant.now().minusSeconds(3600);
        jdbc.update("insert into profile (steamid, library_at) values (?, ?)", SIN_RESPUESTA, Timestamp.from(antes));
        jdbc.update("insert into owned_game (steamid, appid, name, minutes, last_played) values (?, 620, 'Portal 2', 600, 0)",
                SIN_RESPUESTA);

        assertThat(library.download(SIN_RESPUESTA, true)).isEmpty();

        assertThat(owned.findBySteamid(SIN_RESPUESTA)).extracting(OwnedGame::getAppid).containsExactly(620L);
        // el intento se anota, para no volver a pedírsela a Steam enseguida
        Timestamp libraryAt = jdbc.queryForObject("select library_at from profile where steamid = ?", Timestamp.class,
                SIN_RESPUESTA);
        assertThat(libraryAt.toInstant()).isAfter(antes);
    }

    @Test
    void siSteamDaJuegosSeSustituyeLaBibliotecaGuardada() {
        library.download(MEOW, true);
        int juegos = owned.findBySteamid(MEOW).size();
        // un juego que ya no está en su biblioteca de Steam
        jdbc.update("insert into owned_game (steamid, appid, name, minutes, last_played) values (?, 999999, 'Viejo', 1, 0)",
                MEOW);

        library.download(MEOW, true);

        assertThat(owned.findBySteamid(MEOW)).hasSize(juegos)
                .extracting(OwnedGame::getAppid).doesNotContain(999999L);
    }
}
