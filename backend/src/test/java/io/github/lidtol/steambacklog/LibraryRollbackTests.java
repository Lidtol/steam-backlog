package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.service.LibraryService;
import io.github.lidtol.steambacklog.steam.SteamSource;
import io.github.lidtol.steambacklog.steam.SteamSource.Game;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * La descarga de la biblioteca es todo o nada. Dentro de una sola transacción marca la fecha de descarga en el perfil,
 * borra los juegos que había y guarda los nuevos: si algo falla a mitad, no puede quedar la biblioteca borrada ni a
 * medias.
 *
 * <p>Para provocar el fallo, Steam (un spy del Steam falso) devuelve el mismo juego dos veces: el segundo choca con
 * {@code uk_owned_game} después de que se haya borrado la biblioteca anterior. Lo que se comprueba después, con
 * consultas que van en otra transacción, es que todo sigue como antes.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class LibraryRollbackTests {

    /** Uno que no está en el Steam falso ni lo usa otro test: la base se comparte. */
    private static final String USER = "76561198000000777";

    @MockitoSpyBean
    SteamSource steam;

    @Autowired
    LibraryService library;

    @Autowired
    OwnedGameRepository owned;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void siFallaAMitadNoSePierdeLaBibliotecaAnterior() {
        doReturn(Optional.of(List.of(game(620), game(730)))).when(steam).ownedGames(USER);
        library.download(USER, false);
        Timestamp before = libraryAt();
        assertThat(owned.appids(USER)).isEqualTo(Set.of(620L, 730L));

        doReturn(Optional.of(List.of(game(440), game(570), game(570)))).when(steam).ownedGames(USER);
        assertThatThrownBy(() -> library.download(USER, false)).isInstanceOf(DataIntegrityViolationException.class);

        // ni se ha borrado la biblioteca anterior, ni ha quedado guardado el 440, ni ha cambiado la fecha de descarga
        assertThat(owned.appids(USER)).isEqualTo(Set.of(620L, 730L));
        assertThat(libraryAt()).isEqualTo(before);
    }

    private Timestamp libraryAt() {
        return jdbc.queryForObject("select library_at from profile where steamid = ?", Timestamp.class, USER);
    }

    private static Game game(long appid) {
        return new Game(appid, "Juego " + appid, 60, 0);
    }
}
