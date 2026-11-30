package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.exception.ApiException;
import io.github.lidtol.steambacklog.service.LibraryService;
import io.github.lidtol.steambacklog.service.StateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** Las claves foráneas de V5: todo lo de un perfil le pertenece y se borra con él. */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class ForeignKeyTests {

    private static final String MEOW = "76561198000000001";

    @Autowired
    StateService state;

    @Autowired
    LibraryService library;

    @Autowired
    JdbcTemplate jdbc;

    private int count(String table, String steamid) {
        return jdbc.queryForObject("select count(*) from " + table + " where steamid = ?", Integer.class, steamid);
    }

    /**
     * Antes, guardar un estado de un perfil sin biblioteca lo daba de alta. Ahora solo se guarda lo de juegos de su
     * biblioteca: sin ella se responde 409 y no se crea nada, ni siquiera el perfil.
     */
    @Test
    void sinBibliotecaNoSeGuardaNadaNiSeDaDeAlta() {
        String user = "76561198000000097";
        assertThatThrownBy(() -> state.setStatus(user, 620, "pasado"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409));
        assertThatThrownBy(() -> state.saveDuel(user, 620, 413150, 620))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409));

        assertThat(count("profile", user)).isZero();
        assertThat(count("game_status", user)).isZero();
        assertThat(count("duel", user)).isZero();
    }

    @Test
    void laBaseDeDatosNoAdmiteDatosDeUnPerfilQueNoExiste() {
        assertThatThrownBy(() -> jdbc.update(
                "insert into game_status (steamid, appid, status) values ('76561198000000096', 620, 'pasado')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void alBorrarUnPerfilSeBorranSusDatos() {
        library.download(MEOW, true);
        state.setStatus(MEOW, 620, "jugando");
        state.dismissEndless(MEOW, 620);
        assertThat(count("owned_game", MEOW)).isPositive();
        assertThat(count("achievement_progress", MEOW)).isPositive();

        jdbc.update("delete from profile where steamid = ?", MEOW);

        assertThat(count("owned_game", MEOW)).isZero();
        assertThat(count("game_status", MEOW)).isZero();
        assertThat(count("achievement_progress", MEOW)).isZero();
        assertThat(count("endless_dismissed", MEOW)).isZero();
    }
}
