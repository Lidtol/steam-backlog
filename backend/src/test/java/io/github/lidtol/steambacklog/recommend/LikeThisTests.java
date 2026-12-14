package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.recommend.LikeThis.Match;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LikeThisTests {

    private static final Map<Long, List<String>> TAGS = Map.of(
            1L, List.of("Deckbuilding", "Roguelike", "Card Game", "Indie"),
            2L, List.of("Deckbuilding", "Card Game", "Strategy", "Indie"),
            3L, List.of("Roguelike", "Action", "Indie"),
            4L, List.of("Cozy", "Farming Sim", "Indie"),
            5L, List.of());

    @Test
    void ordenaDeMasAMenosParecidoYDiceQueComparten() {
        List<Match> out = LikeThis.to(1, TAGS, Set.of(1L, 2L, 3L, 4L, 5L), 10);
        assertThat(out).extracting(Match::appid).containsExactly(2L, 3L); // 4 solo comparte Indie, que lo tienen todos
        assertThat(out.get(0).shared()).containsExactly("Deckbuilding", "Card Game");
        assertThat(out.get(0).similarity()).isGreaterThan(out.get(1).similarity()).isLessThanOrEqualTo(1.0);
        assertThat(out.get(1).shared()).containsExactly("Roguelike");
    }

    @Test
    void soloBuscaEntreLosCandidatosYRespetaElLimite() {
        assertThat(LikeThis.to(1, TAGS, Set.of(3L, 4L), 10)).extracting(Match::appid).containsExactly(3L);
        assertThat(LikeThis.to(1, TAGS, Set.of(2L, 3L), 1)).extracting(Match::appid).containsExactly(2L);
    }

    @Test
    void sinEtiquetasNoHayParecidos() {
        assertThat(LikeThis.to(5, TAGS, Set.of(1L, 2L, 3L), 10)).isEmpty();
        assertThat(LikeThis.to(99, TAGS, Set.of(1L, 2L, 3L), 10)).isEmpty();
    }
}
