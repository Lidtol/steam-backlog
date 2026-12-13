package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.recommend.ContentScorer.Candidate;
import io.github.lidtol.steambacklog.recommend.ContentScorer.Match;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** «Me gusta» y «No me interesa» en los dos recomendadores por contenido. */
class FeedbackScorerTests {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final List<String> ROGUE = List.of("Roguelike", "Action", "Indie");
    /** Sin «Indie»: así opinar de un cozy no mueve a los roguelikes, que no comparten nada con él. */
    private static final List<String> COZY = List.of("Cozy", "Farming Sim", "Relaxing");
    private static final List<String> SOULS = List.of("Souls-like", "Difficult", "Indie");

    private static Item item(long appid, long hours, Status status, List<String> tags) {
        return new Item(appid, hours * 60, status, tags, null);
    }

    private static List<Long> order(List<Scored> scored) {
        return scored.stream().map(Scored::appid).toList();
    }

    private static final List<Item> LIBRARY = List.of(
            item(1, 100, Status.PASADO, ROGUE),
            item(2, 0, Status.SIN_TOCAR, COZY), // del que se opina
            item(10, 0, Status.SIN_TOCAR, COZY),
            item(11, 0, Status.SIN_TOCAR, SOULS),
            item(12, 0, Status.SIN_TOCAR, ROGUE));

    @Test
    void loQueNoTeInteresaDejaDeSerCandidatoYBajaASusParecidos() {
        List<Scored> before = BacklogScorer.score(LIBRARY, List.of(), 0, false, Map.of(), NOW, new Random(1));
        List<Scored> after = BacklogScorer.score(LIBRARY, List.of(), 0, false, Map.of(2L, -1), NOW, new Random(1));
        assertThat(order(before)).contains(2L);
        assertThat(order(after)).doesNotContain(2L);
        assertThat(affinity(after, 10)).isLessThan(affinity(before, 10)); // el otro cozy baja
        assertThat(affinity(after, 10)).isNegative(); // ahora resta, como un abandono
        assertThat(order(after).getFirst()).isEqualTo(12L); // el roguelike sigue primero
    }

    @Test
    void unMeGustaSubeASusParecidosPeroNoAEseMismoJuego() {
        List<Scored> before = BacklogScorer.score(LIBRARY, List.of(), 0, false, Map.of(), NOW, new Random(1));
        List<Scored> after = BacklogScorer.score(LIBRARY, List.of(), 0, false, Map.of(2L, 1), NOW, new Random(1));
        assertThat(affinity(after, 10)).isGreaterThan(affinity(before, 10));
        assertThat(order(after).indexOf(10L)).isLessThan(order(after).indexOf(11L));
        assertThat(affinity(after, 2)).isEqualTo(affinity(before, 2)); // su propio «me gusta» no cuenta para él
    }

    @Test
    void enElCatalogoLoQueNoTeInteresaNoSeRecomiendaYLoQueTeGustaTiraDeSusParecidos() {
        List<TasteProfile.Game> mine = List.of(new TasteProfile.Game(1, 100 * 60, Status.PASADO, NOW.getEpochSecond()));
        Map<Long, List<String>> tags = Map.of(1L, ROGUE, 50L, COZY);
        List<Candidate> catalog = List.of(
                new Candidate(20, "Roguelike nuevo", ROGUE),
                new Candidate(21, "Cozy nuevo", COZY),
                new Candidate(22, "Otro roguelike", List.of("Roguelike", "Difficult")));
        List<Match> plain = ContentScorer.recommend(mine, id -> tags.getOrDefault(id, List.of()), catalog, NOW, 10);
        assertThat(plain).extracting(Match::appid).doesNotContain(21L); // nada cozy en tu perfil

        // te gusta un cozy que no tienes (50): ahora sale el cozy nuevo; y el roguelike 22 no te interesa
        List<Match> withFeedback = ContentScorer.recommend(mine, id -> tags.getOrDefault(id, List.of()), catalog,
                Map.of(50L, 1, 22L, -1), NOW, 10);
        assertThat(withFeedback).extracting(Match::appid).contains(21L).doesNotContain(22L);
    }

    private static double affinity(List<Scored> scored, long appid) {
        return scored.stream().filter(s -> s.appid() == appid).findFirst().orElseThrow().affinity();
    }
}
