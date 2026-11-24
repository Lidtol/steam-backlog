package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void guardarAlgoDeUnPerfilSinCargarLoDaDeAlta() {
        String user = "76561198000000097";
        state.setStatus(user, 620, "pasado");
        state.saveDuel(user, 620, 413150, 620);

        assertThat(count("profile", user)).isEqualTo(1);
        assertThat(count("game_status", user)).isEqualTo(1);
        assertThat(count("duel", user)).isEqualTo(1);
        // nunca se ha descargado su biblioteca
        assertThat(jdbc.queryForObject("select library_at from profile where steamid = ?", Object.class, user)).isNull();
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
