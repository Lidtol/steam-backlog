package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.lidtol.steambacklog.controller.RecommendationController;
import io.github.lidtol.steambacklog.controller.StateController;
import io.github.lidtol.steambacklog.controller.SteamController;
import io.github.lidtol.steambacklog.dto.BacklogGameDto;
import io.github.lidtol.steambacklog.dto.CompareDto;
import io.github.lidtol.steambacklog.dto.DuelBody;
import io.github.lidtol.steambacklog.dto.GameDto;
import io.github.lidtol.steambacklog.dto.LikeThisDto;
import io.github.lidtol.steambacklog.dto.SimilarDto;
import io.github.lidtol.steambacklog.dto.StateDto;
import io.github.lidtol.steambacklog.dto.StatusBody;
import io.github.lidtol.steambacklog.dto.SuggestionDto;
import io.github.lidtol.steambacklog.exception.InvalidDataException;
import io.github.lidtol.steambacklog.exception.PrivateProfileException;
import io.github.lidtol.steambacklog.recommend.HybridScorer;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.steam.GameCatalog;
import io.github.lidtol.steambacklog.steam.SteamSource.StoreInfo;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Estados, duelos y recomendaciones con el Steam falso y la base de datos en memoria del perfil offline. Se llama a
 * los controladores directamente con el SteamID que pondría la sesión; la seguridad se prueba en SecurityTests.
 */
@SpringBootTest(properties = "steam.api-key=")
@ActiveProfiles("offline")
class RecommendationTests {

    private static final String MEOW = "76561198000000001";
    private static final String NUEVO = "76561198000000005";
    private static final String PRIVADO = "76561198000000004";
    private static final String PIXEL = "76561198000000006";

    @Autowired
    StateController state;

    @Autowired
    RecommendationController recommendations;

    @Autowired
    OwnedGameRepository owned;

    @Autowired
    ProfileRepository profiles;

    @Autowired
    SteamController api;

    @Autowired
    EnrichmentService enrichment;

    @Autowired
    GameCatalog catalog;

    @Test
    void guardaEstadosYDuelos() {
        String user = "76561198000000099";
        profiles.ensure(user);
        // solo se guardan estados y duelos de juegos de su biblioteca (lo ajeno, en ValidationTests)
        List.of(620L, 413150L).forEach(appid -> owned.save(new OwnedGame(user, appid, "Juego " + appid, 0, 0)));
        state.setStatus(user, "620", new StatusBody("pasado"));
        state.setStatus(user, "620", new StatusBody("abandonado")); // se actualiza, no se duplica
        state.setStatus(user, "413150", new StatusBody("jugando"));
        state.setStatus(user, "413150", new StatusBody("")); // vacío: se borra
        state.saveDuel(user, new DuelBody(620L, 413150L, 620L));
        assertThat(state.state(user)).isEqualTo(new StateDto(Map.of(620L, "abandonado"), Map.of("620|413150", 620L)));

        assertThatThrownBy(() -> state.setStatus(user, "620", new StatusBody("regular")))
                .isInstanceOf(InvalidDataException.class);
        assertThatThrownBy(() -> state.saveDuel(user, new DuelBody(1L, 2L, 3L))).isInstanceOf(InvalidDataException.class);
    }

    @Test
    void alMezclarConLoDelNavegadorGanaElServidor() {
        String user = "76561198000000091"; // uno que no use otro test: la base se comparte
        profiles.ensure(user);
        // solo se mezclan juegos de su biblioteca: tiene todos, para probar aquí solo la mezcla (lo ajeno, en ValidationTests)
        List.of(1L, 2L, 3L, 4L, 5L).forEach(appid -> owned.save(new OwnedGame(user, appid, "Juego " + appid, 0, 0)));
        state.setStatus(user, "1", new StatusBody("pasado"));
        StateDto merged = state.merge(user, new StateDto(
                Map.of(1L, "abandonado", 2L, "jugando", 3L, "inventado"),
                Map.of("1|2", 2L, "5|4", 5L, "7|8", 9L))); // los dos últimos no son válidos
        assertThat(merged).isEqualTo(new StateDto(Map.of(1L, "pasado", 2L, "jugando"), Map.of("1|2", 2L)));
    }

    @Test
    void cargarUnaBibliotecaLaGuardaEnLaBaseDeDatos() {
        api.games(NUEVO, NUEVO);
        assertThat(owned.findBySteamid(NUEVO)).hasSize(2);
    }

    @Test
    void ordenaElBacklogPorAfinidad() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW); // las etiquetas llegan en segundo plano
        List<BacklogGameDto> out = recommendations.backlog(MEOW, 0, false, null);
        List<Long> ids = out.stream().map(BacklogGameDto::appid).toList();
        // Hades II se parece a Hades (120 h) y Monster Train a Slay the Spire y Balatro; Portal 2 no se parece a nada
        assertThat(ids.indexOf(1145350L)).isLessThan(ids.indexOf(620L));
        assertThat(ids.indexOf(1102190L)).isLessThan(ids.indexOf(620L));
        assertThat(out.get(ids.indexOf(1145350L)).reasons()).contains("Roguelike");
    }

    /**
     * Con PIXEL (roguelikes, como MEOW) la compatibilidad es mayor que con un perfil de soulslikes. Los comunes
     * incluyen Hades; lo que te propone de PIXEL no lo tienes ya. Comparar contigo mismo no tiene sentido.
     */
    @Test
    void compararConOtroPerfil() {
        api.games(MEOW, MEOW);
        CompareDto pixel = recommendations.compare(MEOW, PIXEL);
        CompareDto souls = recommendations.compare(MEOW, "76561198000000002");
        assertThat(pixel.steamid()).isEqualTo(PIXEL);
        assertThat(pixel.compatibility()).isBetween(1, 100).isGreaterThan(souls.compatibility());
        assertThat(pixel.commonCount()).isEqualTo(pixel.common().size()).isGreaterThanOrEqualTo(4);
        assertThat(pixel.common()).extracting(CompareDto.CommonGame::appid).contains(1145360L);
        CompareDto.CommonGame hades = pixel.common().stream().filter(c -> c.appid() == 1145360L).findFirst().orElseThrow();
        assertThat(hades.myHours()).isEqualTo(120.0);
        assertThat(hades.theirHours()).isEqualTo(140.0);
        List<Long> mine = owned.findBySteamid(MEOW).stream().map(OwnedGame::getAppid).toList();
        assertThat(pixel.forYou()).isNotEmpty().extracting(CompareDto.Pick::appid).doesNotContainAnyElementsOf(mine);

        assertThatThrownBy(() -> recommendations.compare(MEOW, MEOW)).isInstanceOf(InvalidDataException.class);
        assertThatThrownBy(() -> recommendations.compare(MEOW, PRIVADO)).isInstanceOf(PrivateProfileException.class);
    }

    /** Parecidos a Slay the Spire en tu backlog: primero Monster Train, por las cartas; nunca el propio juego. */
    @Test
    void parecidosAUnJuegoDeTuBiblioteca() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);
        List<LikeThisDto> out = recommendations.like(MEOW, "646570");
        assertThat(out).isNotEmpty();
        assertThat(out.get(0).appid()).isEqualTo(1102190L); // Monster Train
        assertThat(out.get(0).shared()).contains("Deckbuilding");
        assertThat(out).extracting(LikeThisDto::appid).doesNotContain(646570L, 1145360L); // ni él ni Hades (jugado)
        assertThat(recommendations.like(MEOW, "1145360").get(0).appid()).isEqualTo(1145350L); // Hades → Hades II
    }

    /**
     * Con poco tiempo solo salen los juegos a los que les queda como mucho ese tiempo (o de duración desconocida); con
     * tiempo de sobra, los mismos que sin límite.
     */
    @Test
    void conPocoTiempoSoloSalenLosQueCaben() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);
        Map<Long, Long> minutes = owned.findBySteamid(MEOW).stream()
                .collect(java.util.stream.Collectors.toMap(OwnedGame::getAppid, OwnedGame::getMinutes));
        List<BacklogGameDto> all = recommendations.backlog(MEOW, 0, false, null);
        List<BacklogGameDto> evening = recommendations.backlog(MEOW, 0, false, 4.0);

        assertThat(evening).allSatisfy(g -> {
            if (g.duration() != null) assertThat(g.duration() - minutes.get(g.appid()) / 60.0).isLessThanOrEqualTo(4.0);
        });
        List<Long> kept = evening.stream().map(BacklogGameDto::appid).toList();
        assertThat(all).filteredOn(g -> !kept.contains(g.appid()))
                .isNotEmpty() // alguno no cabe en una tarde
                .allSatisfy(g -> assertThat(g.duration() - minutes.get(g.appid()) / 60.0).isGreaterThan(4.0));
        assertThat(recommendations.backlog(MEOW, 0, false, 1000.0)).extracting(BacklogGameDto::appid)
                .containsExactlyInAnyOrderElementsOf(all.stream().map(BacklogGameDto::appid).toList());
    }

    @Test
    void recomiendaJuegosDePerfilesParecidos() {
        var result = recommendations.similar(MEOW);
        assertThat(result.neighbors()).isPositive();
        List<Long> ids = ids(result);
        List<Long> mine = api.games(MEOW, MEOW).stream().map(GameDto::appid).toList();
        assertThat(ids).isNotEmpty().doesNotContainAnyElementsOf(mine);
        // PixelRogue (el más parecido) le ha echado 300 h a Isaac
        assertThat(ids.subList(0, 5)).contains(250900L);
        // MeowTester tiene pocos vecinos, así que Isaac puede salir por contenido, pero lo han jugado sus vecinos
        assertThat(fromNeighbors(result)).contains(250900L);
    }

    /**
     * El arranque en frío: «nuevo» no tiene amigos y solo ha jugado a Stardew Valley, así que nadie comparte con él
     * 2 juegos jugados. Sin el híbrido no recibiría nada; con él, juegos del catálogo que encajan con su perfil.
     */
    @Test
    void sinAmigosNiVecinosRecomiendaPorContenido() {
        var result = recommendations.similar(NUEVO);
        assertThat(result.neighbors()).isZero();
        assertThat(result.weight()).isZero();
        assertThat(result.games()).hasSizeGreaterThanOrEqualTo(10);

        List<Long> mine = api.games(NUEVO, NUEVO).stream().map(GameDto::appid).toList();
        List<String> stardew = catalog.tags(413150).orElseThrow();
        for (SuggestionDto s : result.games().subList(0, 10)) {
            assertThat(mine).doesNotContain(s.appid());
            assertThat(s.source()).isEqualTo(HybridScorer.CONTENT);
            assertThat(s.players()).isZero();
            // las etiquetas que lo explican son suyas y del juego, y lo explica Stardew Valley (lo único que ha jugado)
            assertThat(s.tags()).isNotEmpty().isSubsetOf(stardew).isSubsetOf(catalog.tags(s.appid()).orElseThrow());
            assertThat(s.because()).containsExactly("Stardew Valley");
        }
        // el que más encaja comparte con Stardew Valley al menos 3 etiquetas
        assertThat(catalog.tags(result.games().getFirst().appid()).orElseThrow())
                .filteredOn(stardew::contains).hasSizeGreaterThanOrEqualTo(3);
    }

    /**
     * Las recomendaciones dicen a qué juegos tuyos se parecen. Los recomendados que solo tienen amigos llegan sin
     * etiquetas, así que la primera consulta los pone en la cola y, cuando se enriquecen, ya salen con explicación.
     */
    @Test
    void explicaPorQueRecomiendaCadaJuego() {
        api.games(MEOW, MEOW);
        EnrichmentWait.untilDone(enrichment, MEOW);
        recommendations.similar(MEOW);
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(100)).until(() ->
                recommendations.similar(MEOW).games().stream().filter(g -> g.appid() == 250900L)
                        .anyMatch(g -> !g.because().isEmpty()));
        List<String> mine = owned.findBySteamid(MEOW).stream().map(g -> g.getName()).toList();
        SuggestionDto isaac = recommendations.similar(MEOW).games().stream()
                .filter(g -> g.appid() == 250900L).findFirst().orElseThrow();
        assertThat(isaac.because()).hasSizeBetween(1, 2).isSubsetOf(mine);
    }

    @Test
    void soloSeCarganLosPerfilesQueCompartenJuegosJugados() {
        recommendations.similar(MEOW); // descarga a sus amigos
        List<Long> played = owned.findBySteamid(MEOW).stream().filter(g -> g.getMinutes() > 0).map(g -> g.getAppid()).toList();
        // PixelRogue comparte 6 juegos jugados, CozyCorner 5 y MetroidMaker 3; SoulsEnjoyer y CoopSquad, solo 1
        assertThat(owned.sharingPlayed(MEOW, played, 2))
                .contains(PIXEL, "76561198000000007", "76561198000000008")
                .doesNotContain(MEOW, "76561198000000002", "76561198000000003");
    }

    /** Si vuelve a salir, es por sus etiquetas: ya no lo recomienda ningún vecino. */
    @Test
    void elAbandonoDeUnVecinoNoCuentaComoRecomendacion() {
        assertThat(fromNeighbors(recommendations.similar(MEOW))).contains(250900L);
        // PixelRogue, el único que tiene Isaac, lo marca como abandonado en la app
        state.setStatus(PIXEL, "250900", new StatusBody("abandonado"));
        try {
            assertThat(fromNeighbors(recommendations.similar(MEOW))).doesNotContain(250900L);
        } finally {
            state.setStatus(PIXEL, "250900", new StatusBody(""));
        }
    }

    @Test
    void loQueLaTiendaNoDiceQueSeaUnJuegoSeSabe() {
        catalog.saveStore(999001, new StoreInfo(true, false, ""), "Banda sonora", null, "music", null);
        catalog.saveStore(999002, new StoreInfo(true, false, ""), "Un juego", null, "game", null);
        assertThat(catalog.notGames(List.of(999001L, 999002L, 999003L))).containsExactly(999001L);
    }

    private static List<Long> ids(SimilarDto result) {
        return result.games().stream().map(SuggestionDto::appid).toList();
    }

    /** Los que ha jugado algún perfil parecido. */
    private static List<Long> fromNeighbors(SimilarDto result) {
        return result.games().stream().filter(g -> g.players() > 0).map(SuggestionDto::appid).toList();
    }

    @Test
    void perfilPrivadoSinRecomendaciones() {
        assertThatThrownBy(() -> recommendations.similar(PRIVADO))
                .isInstanceOf(PrivateProfileException.class);
    }
}
