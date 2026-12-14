package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Los algoritmos de recomendación, sin base de datos ni Steam. */
class ScorerTests {

    private static final List<String> ROGUE = List.of("Roguelike", "Action", "Indie");
    private static final List<String> COZY = List.of("Cozy", "Farming Sim", "Indie");
    private static final List<String> SOULS = List.of("Souls-like", "Difficult", "Indie");

    private static Item item(long appid, long hours, Status status, List<String> tags) {
        return new Item(appid, hours * 60, status, tags, null);
    }

    private static List<Long> order(List<Scored> scored) {
        return scored.stream().map(Scored::appid).toList();
    }

    @Test
    void recomiendaLoParecidoALoMasJugado() {
        List<Item> items = List.of(
                item(1, 200, Status.PASADO, ROGUE),
                item(2, 3, Status.PENDIENTE, COZY),
                item(10, 0, Status.SIN_TOCAR, COZY),
                item(11, 0, Status.SIN_TOCAR, ROGUE));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        assertThat(order(out)).startsWith(11L).doesNotContain(1L); // los pasados no son candidatos
        assertThat(out.getFirst().reasons()).contains("Roguelike").doesNotContain("Indie"); // Indie lo tienen todos
    }

    @Test
    void loAbandonadoRestaAfinidad() {
        List<Item> items = List.of(
                item(1, 30, Status.ABANDONADO, SOULS),
                item(2, 10, Status.PASADO, COZY),
                item(10, 0, Status.SIN_TOCAR, SOULS),
                item(11, 0, Status.SIN_TOCAR, COZY));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        assertThat(order(out)).containsExactly(11L, 10L);
        assertThat(out.getLast().affinity()).isNegative();
    }

    @Test
    void losDuelosEnsenanQueEtiquetasPrefieres() {
        List<Item> items = List.of(
                item(10, 0, Status.SIN_TOCAR, ROGUE),
                item(11, 0, Status.SIN_TOCAR, COZY),
                item(12, 0, Status.SIN_TOCAR, ROGUE),
                item(13, 0, Status.SIN_TOCAR, COZY));
        // siempre gana lo cozy
        List<DuelResult> duels = List.of(new DuelResult(11, 10), new DuelResult(13, 12));
        Map<Long, Double> score = new java.util.HashMap<>();
        BacklogScorer.score(items, duels, 0, new Random(1)).forEach(s -> score.put(s.appid(), s.score()));
        assertThat(score.get(11L)).isEqualTo(score.get(13L)).isGreaterThan(score.get(10L)).isGreaterThan(score.get(12L));
    }

    @Test
    void wilsonNoSeFiaDePocasResenas() {
        double pocas = BacklogScorer.wilson(new Reviews(10, 0));
        double muchas = BacklogScorer.wilson(new Reviews(98_000, 2_000));
        assertThat(pocas).isLessThan(muchas);
        assertThat(muchas).isCloseTo(0.979, within(0.002));
        assertThat(BacklogScorer.wilson(new Reviews(0, 0))).isEqualTo(BacklogScorer.UNKNOWN_QUALITY);
    }

    @Test
    void mmrSeparaLosJuegosCasiIguales() {
        List<Item> items = List.of(
                item(1, 100, Status.PASADO, ROGUE),
                item(2, 60, Status.PASADO, COZY),
                item(10, 0, Status.SIN_TOCAR, ROGUE),
                item(11, 0, Status.SIN_TOCAR, ROGUE),
                item(12, 0, Status.SIN_TOCAR, COZY));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        // sin MMR irían los dos roguelikes primero; con MMR el cozy se cuela en segundo lugar
        assertThat(order(out).get(1)).isEqualTo(12L);
    }

    @Test
    void sinEtiquetasPuntuaPorResenasYEstado() {
        List<Item> items = List.of(
                new Item(10, 0, Status.SIN_TOCAR, null, new Reviews(50, 50)),
                new Item(11, 0, Status.SIN_TOCAR, null, new Reviews(9_000, 100)),
                new Item(12, 60, Status.JUGANDO, null, null));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        assertThat(order(out)).containsExactly(12L, 11L, 10L);
    }

    // ---- Última partida y duración

    private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

    private static long daysAgo(int days) {
        return NOW.minus(Duration.ofDays(days)).getEpochSecond();
    }

    @Test
    void loJugadoHaceTiempoPesaMenosEnTuPerfil() {
        Item reciente = new Item(1, 6000, Status.PASADO, ROGUE, null, daysAgo(1), null);
        Item antiguo = new Item(2, 6000, Status.PASADO, COZY, null, daysAgo(1500), null);
        assertThat(BacklogScorer.weight(reciente, NOW)).isGreaterThan(BacklogScorer.weight(antiguo, NOW));
        // nunca menos de la mitad: lo que te gustó sigue diciendo algo de ti
        assertThat(BacklogScorer.weight(antiguo, NOW)).isGreaterThan(0.5 * BacklogScorer.weight(reciente, NOW) * 0.99);

        List<Item> items = List.of(reciente, antiguo,
                new Item(10, 0, Status.SIN_TOCAR, ROGUE, null),
                new Item(11, 0, Status.SIN_TOCAR, COZY, null));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, false, NOW, new Random(1));
        assertThat(order(out)).startsWith(10L); // a igualdad de horas, gana lo parecido a lo reciente
    }

    @Test
    void loAbiertoHacePocoSubeEnLaLista() {
        List<Item> items = List.of(
                new Item(10, 120, Status.PENDIENTE, null, null, daysAgo(400), null),
                new Item(11, 120, Status.PENDIENTE, null, null, daysAgo(2), null));
        assertThat(order(BacklogScorer.score(items, List.of(), 0, false, NOW, new Random(1)))).containsExactly(11L, 10L);
    }

    @Test
    void siPidesCortosGanaLoQueTeQuedaPocoPorAcabar() {
        List<Item> items = List.of(
                new Item(10, 0, Status.SIN_TOCAR, null, null, 0, 60.0),
                new Item(11, 0, Status.SIN_TOCAR, null, null, 0, null), // duración desconocida
                new Item(12, 25 * 60, Status.PENDIENTE, null, null, 0, 30.0)); // 30 h, pero ya lleva 25
        assertThat(order(BacklogScorer.score(items, List.of(), 0, true, NOW, new Random(1)))).containsExactly(12L, 11L, 10L);
        // sin pedirlo, la duración no cuenta
        List<Scored> normal = BacklogScorer.score(items, List.of(), 0, false, NOW, new Random(1));
        assertThat(normal.get(0).score()).isEqualTo(normal.get(1).score());
        assertThat(normal).allMatch(s -> s.appid() != 10 || s.duration() == 60.0);
    }

    // ---- Filtrado colaborativo

    private static Played p(long appid, double hours) {
        return new Played(appid, "Juego " + appid, Math.round(hours * 60));
    }

    @Test
    void recomiendaLoQueJueganLosPerfilesParecidos() {
        List<Played> me = List.of(p(1, 100), p(2, 50), p(3, 20), p(4, 0));
        Map<String, List<Played>> others = Map.of(
                "parecido", List.of(p(1, 80), p(2, 40), p(3, 10), p(100, 120), p(101, 1)),
                "distinto", List.of(p(50, 300), p(51, 200), p(1, 1), p(200, 500)),
                "tieneLoMio", List.of(p(4, 30), p(1, 10)));
        var result = SimilarScorer.recommend(me, Set.of(), others, id -> List.of(), 10);
        List<Long> ids = result.games().stream().map(SimilarScorer.Suggestion::appid).toList();
        assertThat(ids.getFirst()).isEqualTo(100L); // muchas horas en un perfil muy parecido
        assertThat(ids.indexOf(100L)).isLessThan(ids.indexOf(101L)); // más horas, más arriba
        assertThat(ids).doesNotContain(1L, 2L, 3L, 4L); // nada de lo que ya tengo, aunque no lo haya jugado
        var top = result.games().getFirst();
        assertThat(top.players()).isEqualTo(1);
        assertThat(top.hours()).isEqualTo(120.0);
    }

    @Test
    void unSoloJuegoEnComunPesaPoco() {
        Map<Long, Double> me = SimilarScorer.vector(List.of(p(1, 10), p(2, 10), p(3, 10)));
        double uno = SimilarScorer.similarity(me, SimilarScorer.vector(List.of(p(1, 10))));
        double tres = SimilarScorer.similarity(me, SimilarScorer.vector(List.of(p(1, 10), p(2, 10), p(3, 10))));
        assertThat(uno).isLessThan(tres);
        assertThat(tres).isCloseTo(0.5, within(1e-9)); // coseno 1 × 3/(3+3)
    }

    @Test
    void sinPerfilesParecidosNoRecomiendaNada() {
        var result = SimilarScorer.recommend(List.of(p(1, 10)), Set.of(), Map.of("x", List.of(p(2, 10))), id -> List.of(), 10);
        assertThat(result.neighbors()).isZero();
        assertThat(result.games()).isEmpty();
    }

    @Test
    void loAbandonadoNoSirveParaBuscarParecidos() {
        List<Played> me = List.of(p(1, 50), p(2, 10));
        // "otro" está para que el juego 1 no lo tenga todo el mundo (si no, su IDF sería 0 y no diría nada)
        Map<String, List<Played>> others = Map.of("fanDel1", List.of(p(1, 100), p(100, 50)), "otro", List.of(p(300, 5)));
        assertThat(SimilarScorer.recommend(me, Set.of(), others, id -> List.of(), 10).games()).isNotEmpty();
        assertThat(SimilarScorer.recommend(me, Set.of(1L), others, id -> List.of(), 10).games()).isEmpty();
    }

    private static Played p(long appid, double hours, Status status) {
        return new Played(appid, "Juego " + appid, Math.round(hours * 60), status);
    }

    private static List<Long> ids(SimilarScorer.Result result) {
        return result.games().stream().map(SimilarScorer.Suggestion::appid).toList();
    }

    /**
     * El sesgo de popularidad: el 900 lo tienen todos los perfiles, y con muchas horas (como Counter-Strike o
     * Wallpaper Engine). Sin IDF saldría primero (log(1 + 500) aplasta a log(1 + 20)); con IDF gana el 100, que solo
     * tienen los dos perfiles que se parecen mucho a mí.
     */
    @Test
    void unJuegoQueTieneTodoElMundoNoQuedaPrimero() {
        List<Played> me = List.of(p(1, 40), p(2, 30), p(3, 20));
        Map<String, List<Played>> others = new HashMap<>();
        others.put("gemelo1", List.of(p(1, 40), p(2, 30), p(3, 20), p(100, 20), p(900, 500)));
        others.put("gemelo2", List.of(p(1, 35), p(2, 25), p(3, 25), p(100, 15), p(900, 400)));
        for (int i = 0; i < 6; i++) others.put("otro" + i, List.of(p(900, 800), p(500 + i, 30)));
        List<Long> ids = ids(SimilarScorer.recommend(me, Set.of(), others, id -> List.of(), 10));
        assertThat(ids.getFirst()).isEqualTo(100L);
        assertThat(ids.indexOf(900L)).isGreaterThan(0);
    }

    @Test
    void compartirLoQueTieneTodoElMundoNoHaceParecidos() {
        List<Played> me = List.of(p(7, 100), p(2, 10));
        Map<String, List<Played>> others = Map.of("a", List.of(p(7, 100), p(100, 10)), "b", List.of(p(7, 90), p(200, 10)));
        assertThat(SimilarScorer.idf(SimilarScorer.Popularity.of(me, others), 7)).isZero();
        assertThat(SimilarScorer.recommend(me, Set.of(), others, id -> List.of(), 10).neighbors()).isZero();
    }

    @Test
    void losAbandonosDeLosVecinosNoCuentanYLoPasadoSuma() {
        List<Played> me = List.of(p(1, 30), p(2, 30));
        Map<String, List<Played>> others = Map.of(
                "vecino", List.of(p(1, 30), p(2, 30), p(100, 50, Status.ABANDONADO), p(101, 10, Status.PASADO), p(102, 10)),
                "otro", List.of(p(300, 5)));
        var result = SimilarScorer.recommend(me, Set.of(), others, id -> List.of(), 10);
        // 50 h y abandonado: no le gustó, aunque le echara horas
        assertThat(ids(result)).doesNotContain(100L).startsWith(101L, 102L);
        assertThat(SimilarScorer.rating(p(101, 10, Status.PASADO)))
                .isCloseTo(SimilarScorer.FINISHED_BONUS * SimilarScorer.rating(p(102, 10)), within(1e-9));
    }

    @Test
    void unAbandonoDelVecinoNoLoHaceParecido() {
        Map<Long, Double> me = SimilarScorer.vector(List.of(p(1, 10), p(2, 10)));
        assertThat(SimilarScorer.similarity(me, SimilarScorer.vector(List.of(p(1, 10, Status.ABANDONADO), p(2, 10, Status.ABANDONADO)))))
                .isZero();
    }

    @Test
    void loQueNoEsUnJuegoNoSeRecomienda() {
        List<Played> me = List.of(p(1, 30), p(2, 30));
        Map<String, List<Played>> others = Map.of(
                "vecino", List.of(p(1, 30), p(2, 30), p(100, 500), p(101, 10)), "otro", List.of(p(300, 5)));
        var result = SimilarScorer.recommend(me, Set.of(), others, SimilarScorer.Popularity.of(me, others),
                id -> id != 100L, id -> List.of(), 10);
        assertThat(ids(result)).containsExactly(101L);
    }

    @Test
    void explicaLaRecomendacionConLosJuegosQueMasSeParecen() {
        Map<Long, List<String>> tags = Map.of(
                1L, List.of("Roguelike", "Action", "Mythology"),
                2L, List.of("Roguelike", "Action", "Metroidvania"),
                3L, List.of("Farming Sim", "Cozy"),
                4L, List.of("Roguelike", "Deckbuilding"),
                100L, List.of("Roguelike", "Action", "Pixel Graphics"));
        List<Played> me = List.of(
                new Played(1, "Hades", 6000), new Played(2, "Dead Cells", 3000),
                new Played(3, "Stardew Valley", 9000), new Played(4, "Slay the Spire", 60));
        Map<String, List<Played>> others = Map.of(
                "vecino", List.of(p(1, 50), p(2, 30), p(3, 10), p(100, 40)), "otro", List.of(p(300, 5)));
        var top = SimilarScorer.recommend(me, Set.of(), others, id -> tags.getOrDefault(id, List.of()), 10)
                .games().getFirst();
        assertThat(top.appid()).isEqualTo(100L);
        // Stardew tiene más horas pero no se parece; Slay the Spire se parece algo, pero con 1 h pesa menos
        assertThat(top.because()).containsExactly("Hades", "Dead Cells");
    }

    @Test
    void sinEtiquetasNoHayExplicacion() {
        List<Played> me = List.of(p(1, 30), p(2, 30));
        Map<String, List<Played>> others = Map.of("vecino", List.of(p(1, 30), p(2, 30), p(100, 10)), "otro", List.of(p(300, 5)));
        assertThat(SimilarScorer.recommend(me, Set.of(), others, id -> List.of(), 10).games().getFirst().because()).isEmpty();
    }

    /**
     * Los casos de test-data/status-cases.json, los mismos que prueba backlog.spec.ts en el frontend: así el estado que
     * decide el servidor y el que se ve en la pantalla no pueden separarse sin que falle uno de los dos.
     */
    @Test
    void elEstadoSaleIgualQueEnElFrontend() {
        JsonNode cases = JsonMapper.builder().build()
                .readTree(Path.of("../test-data/status-cases.json").toFile()).path("cases");
        assertThat(cases.size()).isGreaterThan(5);
        for (JsonNode c : cases) {
            // el JSON lo comparte con el frontend: estados como texto, que aquí se pasan al enum
            Status manual = c.path("manual").isNull() ? null : Status.from(c.path("manual").asString()).orElseThrow();
            long minutes = c.path("minutes").asLong();
            Integer unlocked = c.path("unlocked").isNull() ? null : c.path("unlocked").asInt();
            Integer total = c.path("total").isNull() ? null : c.path("total").asInt();
            boolean endless = c.path("endless").asBoolean(), dismissed = c.path("dismissed").asBoolean();
            String name = c.path("name").asString();
            assertThat(StatusResolver.resolve(null, minutes, unlocked, total, endless, dismissed).value())
                    .as(name + " (sin estado manual)").isEqualTo(c.path("auto").asString());
            assertThat(StatusResolver.resolve(manual, minutes, unlocked, total, endless, dismissed).value())
                    .as(name).isEqualTo(c.path("expected").asString());
        }
    }

    // --- Perfil común, recomendador por contenido e híbrido (P1-5) ---

    private static TasteProfile.Game g(long appid, long hours, Status status) {
        return new TasteProfile.Game(appid, hours * 60, status, 0);
    }

    private static ContentScorer.Candidate c(long appid, List<String> tags) {
        return new ContentScorer.Candidate(appid, "Juego " + appid, tags);
    }

    private static final Map<Long, List<String>> MY_TAGS = Map.of(1L, ROGUE, 2L, COZY, 3L, SOULS);

    @Test
    void elPerfilEsElMismoQueElDelBacklog() {
        Item it = new Item(1, 600, Status.PASADO, ROGUE, null, NOW.getEpochSecond() - 86400 * 30, null);
        assertThat(BacklogScorer.weight(it, NOW))
                .isEqualTo(TasteProfile.weight(new TasteProfile.Game(1, 600, Status.PASADO, it.lastPlayed()), NOW));
        assertThat(TasteProfile.weight(g(1, 10, Status.ABANDONADO), NOW)).isNegative();
        assertThat(TasteProfile.weight(g(1, 10, null), NOW)).isEqualTo(TasteProfile.weight(g(1, 10, Status.JUGANDO), NOW));
    }

    @Test
    void porContenidoRecomiendaLoQueEncajaConLoQueJuegas() {
        List<TasteProfile.Game> mine = List.of(g(1, 100, Status.PASADO), g(2, 1, Status.PENDIENTE));
        var out = ContentScorer.recommend(mine, MY_TAGS::get,
                List.of(c(10, COZY), c(11, ROGUE), c(12, List.of("Racing")), c(1, ROGUE)), NOW, 10);
        List<Long> ids = out.stream().map(ContentScorer.Match::appid).toList();
        assertThat(ids).containsExactly(11L, 10L); // las carreras no se parecen a nada y el 1 ya lo tiene
        assertThat(out.getFirst().tags()).contains("Roguelike").doesNotContain("Cozy");
    }

    @Test
    void porContenidoLoAbandonadoResta() {
        List<TasteProfile.Game> mine = List.of(g(1, 5, Status.JUGANDO), g(2, 50, Status.ABANDONADO));
        var out = ContentScorer.recommend(mine, MY_TAGS::get, List.of(c(10, COZY), c(11, ROGUE)), NOW, 10);
        assertThat(out.stream().map(ContentScorer.Match::appid)).containsExactly(11L);
    }

    @Test
    void elPesoDelColaborativoCreceConLosVecinos() {
        assertThat(HybridScorer.weight(0, 5)).isZero();
        assertThat(HybridScorer.weight(1, 5)).isCloseTo(1 / 6.0, within(1e-9));
        assertThat(HybridScorer.weight(5, 5)).isEqualTo(0.5);
        assertThat(HybridScorer.weight(20, 5)).isEqualTo(0.8);
    }

    private static SimilarScorer.Suggestion s(long appid, double score) {
        return new SimilarScorer.Suggestion(appid, "Juego " + appid, score, 2, 10, List.of());
    }

    private static ContentScorer.Match m(long appid, double score) {
        return new ContentScorer.Match(appid, "Juego " + appid, score, List.of("Roguelike"));
    }

    private static final Map<Long, List<String>> HYBRID_TAGS = Map.of(1L, ROGUE, 10L, ROGUE, 11L, COZY, 12L, SOULS,
            13L, List.of("Racing"));

    private static List<String> hybridTags(long appid) {
        return HYBRID_TAGS.getOrDefault(appid, List.of());
    }

    @Test
    void sinVecinosSoloCuentaElContenido() {
        var out = HybridScorer.mix(new SimilarScorer.Result(0, List.of()), List.of(m(10, 0.4), m(11, 0.2)),
                List.of(p(1, 10)), ScorerTests::hybridTags, 5, 10);
        assertThat(out.weight()).isZero();
        assertThat(out.games()).extracting(HybridScorer.Suggestion::appid).containsExactly(10L, 11L);
        assertThat(out.games()).allSatisfy(g -> assertThat(g.source()).isEqualTo(HybridScorer.CONTENT));
        assertThat(out.games().getFirst().score()).isEqualTo(1.0); // normalizado: el mejor vale 1
        assertThat(out.games().getFirst().because()).containsExactly("Juego 1");
        assertThat(out.games().getFirst().tags()).containsExactly("Roguelike");
    }

    /** Las escalas son muy distintas (cientos frente a décimas): sin normalizar, el contenido no saldría nunca. */
    @Test
    void normalizaAntesDeMezclar() {
        var collab = new SimilarScorer.Result(5, List.of(s(12, 300), s(13, 150)));
        var out = HybridScorer.mix(collab, List.of(m(10, 0.3), m(11, 0.15)), List.of(p(1, 10)),
                ScorerTests::hybridTags, 5, 10);
        assertThat(out.weight()).isEqualTo(0.5);
        Map<Long, Double> score = new HashMap<>();
        out.games().forEach(g -> score.put(g.appid(), g.score()));
        assertThat(score.get(12L)).isEqualTo(score.get(10L)).isEqualTo(0.5);
        assertThat(score.get(13L)).isEqualTo(score.get(11L)).isEqualTo(0.25);
        assertThat(out.games()).filteredOn(g -> g.appid() == 12L).first()
                .satisfies(g -> assertThat(g.source()).isEqualTo(HybridScorer.NEIGHBORS))
                .satisfies(g -> assertThat(g.players()).isEqualTo(2))
                .satisfies(g -> assertThat(g.tags()).isEmpty());
    }

    @Test
    void unJuegoDeLasDosListasSumaYSuOrigenEsElQueMasAporta() {
        var collab = new SimilarScorer.Result(20, List.of(s(10, 100), s(12, 50)));
        var out = HybridScorer.mix(collab, List.of(m(10, 0.5), m(11, 0.5)), List.of(p(1, 10)),
                ScorerTests::hybridTags, 5, 10);
        HybridScorer.Suggestion both = out.games().getFirst();
        assertThat(both.appid()).isEqualTo(10L);
        assertThat(both.score()).isCloseTo(0.8 + 0.2, within(1e-9));
        assertThat(both.source()).isEqualTo(HybridScorer.NEIGHBORS);
    }

    /** Lo que le queda a un juego es su duración menos lo jugado; cabe si no pasa de las horas que tienes. */
    @Test
    void caberEnElTiempoQueTienesDescuentaLoJugado() {
        Item corto = new Item(1, 2 * 60, Status.JUGANDO, ROGUE, null, 0, 5.0); // le quedan 3 h
        Item largo = new Item(2, 0, Status.SIN_TOCAR, ROGUE, null, 0, 40.0);
        Item pasado = new Item(3, 50 * 60, Status.JUGANDO, ROGUE, null, 0, 40.0); // más jugado de lo que dura
        Item desconocido = new Item(4, 0, Status.SIN_TOCAR, ROGUE, null, 0, null);

        assertThat(BacklogScorer.hoursLeft(corto)).isEqualTo(3.0);
        assertThat(BacklogScorer.hoursLeft(pasado)).isZero();
        assertThat(BacklogScorer.hoursLeft(desconocido)).isNull();

        assertThat(BacklogScorer.fits(corto, 4)).isTrue();
        assertThat(BacklogScorer.fits(corto, 3)).isTrue(); // justo
        assertThat(BacklogScorer.fits(corto, 2.5)).isFalse();
        assertThat(BacklogScorer.fits(largo, 12)).isFalse();
        assertThat(BacklogScorer.fits(largo, 40)).isTrue();
        assertThat(BacklogScorer.fits(pasado, 0.5)).isTrue();
        assertThat(BacklogScorer.fits(desconocido, 0.5)).isTrue(); // lo desconocido no se descarta
    }
}
