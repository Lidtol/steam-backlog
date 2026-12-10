package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.exception.NotFoundException;
import io.github.lidtol.steambacklog.exception.PrivateProfileException;
import io.github.lidtol.steambacklog.dto.GameDto;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** El perfil offline arranca sin clave de Steam y responde con los datos de resources/fake-steam. */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class OfflineProfileTests {

    private static final String MEOW = "76561198000000001";
    private static final String SOULS = "76561198000000002";
    private static final String COOP = "76561198000000003";

    @Autowired
    SteamController api;

    @Test
    void resuelveSteamIdUrlYVanity() {
        assertThat(api.resolve(MEOW).steamid()).isEqualTo(MEOW);
        assertThat(api.resolve("https://steamcommunity.com/id/meowtester/").steamid()).isEqualTo(MEOW);
        assertThat(api.resolve("SoulsEnjoyer").steamid()).isEqualTo(SOULS);
        assertThatThrownBy(() -> api.resolve("nadie")).isInstanceOf(NotFoundException.class).hasMessageContaining("No encuentro");
    }

    @Test
    void devuelveLaBibliotecaYRechazaPerfilesPrivados() {
        List<GameDto> games = api.games(MEOW, MEOW);
        assertThat(games).hasSize(18).anyMatch(g -> g.name().equals("Hades") && g.minutes() == 7200);
        // última partida inventada: los jugados tienen fecha (como mucho de hace dos años) y los no jugados, 0
        long twoYearsAgo = java.time.Instant.now().minus(java.time.Duration.ofDays(731)).getEpochSecond();
        assertThat(games).allMatch(g -> g.minutes() == 0 ? g.lastPlayed() == 0 : g.lastPlayed() > twoYearsAgo);
        assertThatThrownBy(() -> api.games("76561198000000004", "76561198000000004"))
                .isInstanceOf(PrivateProfileException.class);
    }

    @Test
    void logrosSegunLasHorasJugadas() {
        var stardew = api.achievements(MEOW, "413150"); // 200 h: completo
        assertThat(stardew.achieved()).isEqualTo(stardew.total()).isPositive();
        var celeste = api.achievements(MEOW, "504230"); // 15 h: a medias
        assertThat(celeste.achieved()).isPositive().isLessThan(celeste.total());
    }

    @Test
    void detectaJuegosSinFinalPorEtiquetas() {
        assertThat(api.storeInfo("730").endless()).isTrue(); // Counter-Strike 2
        assertThat(api.storeInfo("413150").endless()).isFalse(); // Stardew Valley, aunque sea multijugador
        assertThat(api.storeInfo("1").known()).isFalse();
        assertThat(api.games(COOP, COOP)).anyMatch(g -> g.appid() == 730);
    }

    @Test
    void etiquetasDeMasAMenosVotada() {
        assertThat(api.tags("1145360").tags()).startsWith("Roguelike", "Action").hasSizeLessThanOrEqualTo(10);
        assertThat(api.tags("1").tags()).isEmpty();
    }
}
