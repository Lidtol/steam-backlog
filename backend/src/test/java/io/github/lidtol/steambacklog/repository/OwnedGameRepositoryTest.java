package io.github.lidtol.steambacklog.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Profile;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Las consultas de {@link OwnedGameRepository} y las restricciones de su tabla, sin web ni servicios: {@code @DataJpaTest}
 * levanta solo JPA, aplica las migraciones de Flyway y deshace cada test al acabar.
 *
 * <p>La base es H2 en modo MySQL (la misma del perfil offline), no la H2 que pondría Spring por defecto, porque las
 * migraciones están escritas para MySQL. {@code flush()} manda los INSERT a la base y {@code clear()} vacía la caché de
 * primer nivel: así lo que se lee después viene de verdad de la base de datos, no de los objetos que siguen en memoria.
 */
@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:repository_tests;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class OwnedGameRepositoryTest {

    private static final String ME = "76561198000000001";
    private static final String FRIEND = "76561198000000002";
    private static final String STRANGER = "76561198000000003";

    @Autowired
    TestEntityManager em;

    @Autowired
    OwnedGameRepository owned;

    @BeforeEach
    void profiles() {
        for (String steamid : List.of(ME, FRIEND, STRANGER)) em.persist(new Profile(steamid, null));
        em.flush();
    }

    private void save(String steamid, long appid, long minutes) {
        em.persist(new OwnedGame(steamid, appid, "Juego " + appid, minutes, 0));
    }

    @Test
    void sabeSiUnJuegoEsSuyoSinCargarLaBiblioteca() {
        save(ME, 620, 100);
        save(ME, 730, 0);
        em.flush();
        em.clear();

        assertThat(owned.existsBySteamidAndAppid(ME, 620)).isTrue();
        assertThat(owned.existsBySteamidAndAppid(ME, 440)).isFalse();
        assertThat(owned.existsBySteamidAndAppid(FRIEND, 620)).isFalse(); // el mismo juego, de otro
        assertThat(owned.countBySteamidAndAppidIn(ME, List.of(620L, 730L, 440L))).isEqualTo(2);
        assertThat(owned.appids(ME)).isEqualTo(Set.of(620L, 730L));
    }

    /** Los totales los suma la base de datos: juegos, juegos con horas y minutos. */
    @Test
    void losTotalesLosCalculaLaBase() {
        save(ME, 620, 100);
        save(ME, 730, 0);
        save(ME, 440, 50);
        em.flush();
        em.clear();

        LibraryTotals totals = owned.totals(ME);

        assertThat(totals.games()).isEqualTo(3);
        assertThat(totals.played()).isEqualTo(2);
        assertThat(totals.minutes()).isEqualTo(150);
    }

    /**
     * El prefiltro del colaborativo: solo perfiles con al menos {@code minCommon} juegos en común jugados (con horas),
     * sin contar al propio usuario.
     */
    @Test
    void elPrefiltroSoloDevuelvePerfilesConJuegosJugadosEnComun() {
        save(ME, 620, 100);
        save(ME, 730, 100);
        save(FRIEND, 620, 10);
        save(FRIEND, 730, 10);
        save(STRANGER, 620, 10);
        save(STRANGER, 730, 0); // lo tiene pero no lo ha jugado: no cuenta
        em.flush();
        em.clear();

        assertThat(owned.sharingPlayed(ME, List.of(620L, 730L), 2)).containsExactly(FRIEND);
        assertThat(owned.sharingPlayed(ME, List.of(620L, 730L), 1)).containsExactlyInAnyOrder(FRIEND, STRANGER);
    }

    /** El borrado en bloque es un DELETE directo: con clear() se comprueba que de verdad no queda nada en la base. */
    @Test
    void borrarLaBibliotecaNoTocaLaDeOtros() {
        save(ME, 620, 100);
        save(FRIEND, 620, 100);
        em.flush();

        owned.deleteAllOf(ME);
        em.clear();

        assertThat(owned.findBySteamid(ME)).isEmpty();
        assertThat(owned.findBySteamid(FRIEND)).hasSize(1);
    }

    /** uk_owned_game: el mismo juego dos veces en una biblioteca lo rechaza la base, no el código. */
    @Test
    void elMismoJuegoDosVecesChocaConLaRestriccionUnica() {
        save(ME, 620, 100);
        em.flush();

        assertThatThrownBy(() -> owned.saveAndFlush(new OwnedGame(ME, 620, "Repetido", 0, 0)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** Clave foránea con profile: no puede haber juegos de un perfil que no existe. */
    @Test
    void unJuegoDeUnPerfilQueNoExisteChocaConLaClaveForanea() {
        assertThatThrownBy(() -> owned.saveAndFlush(new OwnedGame("76561198000000999", 620, "Huérfano", 0, 0)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
