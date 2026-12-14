package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.Compare.Common;
import io.github.lidtol.steambacklog.recommend.Compare.Pick;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CompareTests {

    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final Map<Long, List<String>> TAGS = Map.ofEntries(
            Map.entry(1L, List.of("Roguelike", "Action")),
            Map.entry(2L, List.of("Deckbuilding", "Card Game")),
            Map.entry(3L, List.of("Cozy", "Farming Sim")),
            Map.entry(10L, List.of("Roguelike", "Action", "Bullet Hell")),
            Map.entry(11L, List.of("Cozy", "Relaxing")),
            Map.entry(99L, List.of("Soundtrack")));

    private static Played p(long appid, long hours) {
        return new Played(appid, "Juego " + appid, hours * 60, null);
    }

    private static Compare.Result compare(List<Played> mine, List<Played> theirs) {
        List<TasteProfile.Game> games = mine.stream()
                .map(g -> new TasteProfile.Game(g.appid(), g.minutes(), g.status(), NOW.getEpochSecond()))
                .toList();
        return Compare.of(mine, theirs, SimilarScorer.Popularity.of(mine, Map.of("otro", theirs, "tercero", List.of(p(3, 1)))),
                id -> id != 99, id -> TAGS.getOrDefault(id, List.of()), games, NOW);
    }

    @Test
    void conJuegosEnComunHayCompatibilidadYLosComunesSalenPorHorasDeLosDos() {
        List<Played> mine = List.of(p(1, 100), p(2, 50), p(3, 5));
        Compare.Result r = compare(mine, List.of(p(2, 80), p(1, 10), p(10, 30), p(11, 30), p(99, 5)));
        assertThat(r.compatibility()).isPositive().isLessThanOrEqualTo(1);
        assertThat(r.commonCount()).isEqualTo(2);
        assertThat(r.common()).extracting(Common::appid).containsExactly(2L, 1L); // 50×80 h pesan más que 100×10 h
        assertThat(r.common().getFirst().myMinutes()).isEqualTo(50 * 60);
        assertThat(r.common().getFirst().theirMinutes()).isEqualTo(80 * 60);
    }

    /** Aunque lo tengáis todo los dos (el IDF del colaborativo valdría 0), la compatibilidad no es 0. */
    @Test
    void conPocosPerfilesLoQueTenemosTodosSigueContando() {
        List<Played> mine = List.of(p(1, 100), p(2, 50));
        List<Played> theirs = List.of(p(1, 80), p(2, 60));
        var only2 = SimilarScorer.Popularity.of(mine, Map.of("otro", theirs));
        assertThat(SimilarScorer.idf(only2, 1)).isZero();
        assertThat(Compare.smoothIdf(only2, 1)).isPositive();
        List<TasteProfile.Game> games = List.of();
        Compare.Result r = Compare.of(mine, theirs, only2, id -> true, id -> List.of(), games, NOW);
        assertThat(r.compatibility()).isGreaterThan(0.3);
    }

    @Test
    void deLoSuyoTeProponeLoQueEncajaConTusGustosYNoTienes() {
        List<Played> mine = List.of(p(1, 100), p(3, 1));
        Compare.Result r = compare(mine, List.of(p(1, 10), p(11, 30), p(10, 30), p(99, 50), p(12, 0)));
        // el roguelike antes que el cozy; ni lo que ya tienes, ni lo que no es un juego, ni lo que no ha jugado
        assertThat(r.forYou()).extracting(Pick::appid).containsExactly(10L, 11L);
        assertThat(r.forYou().getFirst().reasons()).contains("Roguelike");
    }

    @Test
    void sinNadaEnComunLaCompatibilidadEsCeroYLoAbandonadoNoCuentaComoGusto() {
        assertThat(compare(List.of(p(1, 100)), List.of(p(3, 100))).compatibility()).isZero();
        List<Played> mine = List.of(new Played(1, "Juego 1", 6000, Status.ABANDONADO), p(2, 10));
        Compare.Result r = compare(mine, List.of(p(1, 100)));
        assertThat(r.compatibility()).isZero(); // lo único en común lo abandonaste
        assertThat(r.commonCount()).isEqualTo(1); // pero lo tenéis los dos
    }
}
