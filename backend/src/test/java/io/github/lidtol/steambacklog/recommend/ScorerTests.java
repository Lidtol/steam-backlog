package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.lidtol.steambacklog.recommend.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import io.github.lidtol.steambacklog.steam.SteamSource.Reviews;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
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

    private static Item item(long appid, long hours, String status, List<String> tags) {
        return new Item(appid, hours * 60, status, tags, null);
    }

    private static List<Long> order(List<Scored> scored) {
        return scored.stream().map(Scored::appid).toList();
    }

    @Test
    void recomiendaLoParecidoALoMasJugado() {
        List<Item> items = List.of(
                item(1, 200, "pasado", ROGUE),
                item(2, 3, "pendiente", COZY),
                item(10, 0, "sin_tocar", COZY),
                item(11, 0, "sin_tocar", ROGUE));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        assertThat(order(out)).startsWith(11L).doesNotContain(1L); // los pasados no son candidatos
        assertThat(out.getFirst().reasons()).contains("Roguelike").doesNotContain("Indie"); // Indie lo tienen todos
    }

    @Test
    void loAbandonadoRestaAfinidad() {
        List<Item> items = List.of(
                item(1, 30, "abandonado", SOULS),
                item(2, 10, "pasado", COZY),
                item(10, 0, "sin_tocar", SOULS),
                item(11, 0, "sin_tocar", COZY));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        assertThat(order(out)).containsExactly(11L, 10L);
        assertThat(out.getLast().affinity()).isNegative();
    }

    @Test
    void losDuelosEnsenanQueEtiquetasPrefieres() {
        List<Item> items = List.of(
                item(10, 0, "sin_tocar", ROGUE),
                item(11, 0, "sin_tocar", COZY),
                item(12, 0, "sin_tocar", ROGUE),
                item(13, 0, "sin_tocar", COZY));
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
                item(1, 100, "pasado", ROGUE),
                item(2, 60, "pasado", COZY),
                item(10, 0, "sin_tocar", ROGUE),
                item(11, 0, "sin_tocar", ROGUE),
                item(12, 0, "sin_tocar", COZY));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, new Random(1));
        // sin MMR irían los dos roguelikes primero; con MMR el cozy se cuela en segundo lugar
        assertThat(order(out).get(1)).isEqualTo(12L);
    }

    @Test
    void sinEtiquetasPuntuaPorResenasYEstado() {
        List<Item> items = List.of(
                new Item(10, 0, "sin_tocar", null, new Reviews(50, 50)),
                new Item(11, 0, "sin_tocar", null, new Reviews(9_000, 100)),
                new Item(12, 60, "jugando", null, null));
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
        Item reciente = new Item(1, 6000, "pasado", ROGUE, null, daysAgo(1), null);
        Item antiguo = new Item(2, 6000, "pasado", COZY, null, daysAgo(1500), null);
        assertThat(BacklogScorer.weight(reciente, NOW)).isGreaterThan(BacklogScorer.weight(antiguo, NOW));
        // nunca menos de la mitad: lo que te gustó sigue diciendo algo de ti
        assertThat(BacklogScorer.weight(antiguo, NOW)).isGreaterThan(0.5 * BacklogScorer.weight(reciente, NOW) * 0.99);

        List<Item> items = List.of(reciente, antiguo,
                new Item(10, 0, "sin_tocar", ROGUE, null),
                new Item(11, 0, "sin_tocar", COZY, null));
        List<Scored> out = BacklogScorer.score(items, List.of(), 0, false, NOW, new Random(1));
        assertThat(order(out)).startsWith(10L); // a igualdad de horas, gana lo parecido a lo reciente
    }

    @Test
    void loAbiertoHacePocoSubeEnLaLista() {
        List<Item> items = List.of(
                new Item(10, 120, "pendiente", null, null, daysAgo(400), null),
                new Item(11, 120, "pendiente", null, null, daysAgo(2), null));
        assertThat(order(BacklogScorer.score(items, List.of(), 0, false, NOW, new Random(1)))).containsExactly(11L, 10L);
    }

    @Test
    void siPidesCortosGanaLoQueTeQuedaPocoPorAcabar() {
        List<Item> items = List.of(
                new Item(10, 0, "sin_tocar", null, null, 0, 60.0),
                new Item(11, 0, "sin_tocar", null, null, 0, null), // duración desconocida
                new Item(12, 25 * 60, "pendiente", null, null, 0, 30.0)); // 30 h, pero ya lleva 25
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
        var result = SimilarScorer.recommend(me, Set.of(), others, id -> Map.of(), 10);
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
        var result = SimilarScorer.recommend(List.of(p(1, 10)), Set.of(), Map.of("x", List.of(p(2, 10))), id -> Map.of(), 10);
        assertThat(result.neighbors()).isZero();
        assertThat(result.games()).isEmpty();
    }

    @Test
    void loAbandonadoNoSirveParaBuscarParecidos() {
        List<Played> me = List.of(p(1, 50), p(2, 10));
        Map<String, List<Played>> others = Map.of("fanDel1", List.of(p(1, 100), p(100, 50)));
        assertThat(SimilarScorer.recommend(me, Set.of(), others, id -> Map.of(), 10).games()).isNotEmpty();
        assertThat(SimilarScorer.recommend(me, Set.of(1L), others, id -> Map.of(), 10).games()).isEmpty();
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
            String manual = c.path("manual").isNull() ? null : c.path("manual").asString();
            long minutes = c.path("minutes").asLong();
            Integer unlocked = c.path("unlocked").isNull() ? null : c.path("unlocked").asInt();
            Integer total = c.path("total").isNull() ? null : c.path("total").asInt();
            boolean endless = c.path("endless").asBoolean(), dismissed = c.path("dismissed").asBoolean();
            String name = c.path("name").asString();
            assertThat(StatusResolver.resolve(null, minutes, unlocked, total, endless, dismissed))
                    .as(name + " (sin estado manual)").isEqualTo(c.path("auto").asString());
            assertThat(StatusResolver.resolve(manual, minutes, unlocked, total, endless, dismissed))
                    .as(name).isEqualTo(c.path("expected").asString());
        }
    }
}
