package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.lidtol.steambacklog.recommend.RecommenderEvaluator.Metrics;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El propio evaluador: si mide mal, las cifras del README no valen nada. */
class RecommenderEvaluatorTests {

    private static Played p(long appid, long hours) {
        return new Played(appid, "Juego " + appid, hours * 60);
    }

    /** Un perfil con {@code played} juegos jugados (el appid 1 es el más jugado) y uno sin abrir (el 99). */
    private static List<Played> library(int played) {
        List<Played> out = new ArrayList<>();
        for (int i = 1; i <= played; i++) out.add(p(i, 100 - i));
        out.add(p(99, 0));
        return out;
    }

    @Test
    void seOcultaEl20PorCientoEntreUnoYCinco() {
        assertThat(RecommenderEvaluator.hiddenCount(5)).isEqualTo(1);
        assertThat(RecommenderEvaluator.hiddenCount(11)).isEqualTo(2);
        assertThat(RecommenderEvaluator.hiddenCount(13)).isEqualTo(3);
        assertThat(RecommenderEvaluator.hiddenCount(40)).isEqualTo(5);
    }

    @Test
    void seOcultanLosMasJugadosYSeSaltaAQuienJuegaPoco() {
        assertThat(RecommenderEvaluator.hidden(library(11))).containsExactlyInAnyOrder(1L, 2L);
        assertThat(RecommenderEvaluator.hidden(library(4))).isEmpty(); // el que no ha abierto no cuenta como jugado
    }

    @Test
    void loOcultoSeQuitaDeLaBibliotecaNoSoloDeLosResultados() {
        Map<String, List<Played>> profiles = new LinkedHashMap<>();
        profiles.put("a", library(10));
        profiles.put("b", List.of(p(1, 5)));
        List<List<Played>> seen = new ArrayList<>();
        // Un recomendador «adivino» que recomienda justo lo que se ha ocultado, si de verdad ya no lo tienes.
        Metrics m = RecommenderEvaluator.evaluate("adivino", (mine, others, k) -> {
            seen.add(mine);
            return mine.stream().anyMatch(g -> g.appid() <= 2) ? List.of() : List.of(1L, 3L);
        }, profiles);

        assertThat(seen).singleElement().satisfies(mine -> assertThat(mine).hasSize(9)); // solo se evalúa «a»
        assertThat(m.users()).isEqualTo(1);
        assertThat(m.hitAtK()).isEqualTo(1);
        assertThat(m.recallAtK()).isCloseTo(0.5, within(1e-9)); // ocultos 1 y 2; sale el 1
    }

    @Test
    void elRecomendadoNoSeVeASiMismoEntreLosDemas() {
        Map<String, List<Played>> profiles = new LinkedHashMap<>();
        profiles.put("a", library(5));
        profiles.put("b", library(5));
        RecommenderEvaluator.evaluate("x", (mine, others, k) -> {
            assertThat(others).hasSize(1);
            return List.of();
        }, profiles);
    }

    @Test
    void masPopularesSinLoQueYaTengo() {
        Map<String, List<Played>> others = Map.of(
                "x", List.of(p(10, 1), p(20, 0), p(30, 1)),
                "y", List.of(p(10, 1), p(20, 3)),
                "z", List.of(p(10, 0), p(40, 9)));
        assertThat(RecommenderEvaluator.MOST_POPULAR.recommend(List.of(p(10, 1)), others, 2)).containsExactly(20L, 30L);
    }
}
