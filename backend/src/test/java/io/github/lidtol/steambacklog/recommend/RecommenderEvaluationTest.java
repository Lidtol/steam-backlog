package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.recommend.FakeSteamData.CatalogGame;
import io.github.lidtol.steambacklog.recommend.RecommenderEvaluator.Metrics;
import io.github.lidtol.steambacklog.recommend.RecommenderEvaluator.Recommender;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * «¿Cómo sé que funciona?»: el recomendador de «¿Qué juegos me recomiendas?» contra el baseline «más populares», con
 * {@link RecommenderEvaluator}. Imprime las tablas que van en el README.
 * <p>
 * Todo es determinista: SimilarScorer no tiene azar (el {@code explore} solo existe en el backlog) y los perfiles
 * generados salen de una semilla fija. Si cambian las cifras es porque ha cambiado el algoritmo o los datos.
 */
class RecommenderEvaluationTest {

    static final long SEED = 2026;
    static final int PER_GROUP = 10;

    static final Map<Long, CatalogGame> CATALOG = FakeSteamData.catalog();

    /**
     * SimilarScorer tal como lo llama RecommendationService: el IDF contado sobre todos los perfiles, pero solo los
     * que comparten al menos {@link SimilarScorer#MIN_COMMON_GAMES} juegos jugados como posibles vecinos (lo que en
     * el servidor hace la consulta de OwnedGameRepository), y las etiquetas del catálogo para el MMR. No hay juegos
     * abandonados ni estados de los vecinos (el evaluador solo ve horas) y en el catálogo falso todo es un juego.
     */
    static final Recommender SIMILAR = (mine, others, k) -> similar(SimilarScorer.MIN_COMMON_GAMES).recommend(mine, others, k);

    static Recommender similar(int minCommon) {
        return (mine, others, k) -> {
            Set<Long> played = new HashSet<>();
            mine.stream().filter(p -> p.minutes() > 0).forEach(p -> played.add(p.appid()));
            Map<String, List<Played>> sharing = new LinkedHashMap<>();
            others.forEach((id, games) -> {
                if (games.stream().filter(p -> p.minutes() > 0 && played.contains(p.appid())).count() >= minCommon) {
                    sharing.put(id, games);
                }
            });
            return SimilarScorer.recommend(mine, Set.of(), sharing, SimilarScorer.Popularity.of(mine, others),
                            appid -> true, appid -> CATALOG.containsKey(appid) ? CATALOG.get(appid).tags() : List.of(), k)
                    .games().stream().map(SimilarScorer.Suggestion::appid).toList();
        };
    }

    static Map<String, List<Played>> fakeSteamPlusGenerated() {
        Map<String, List<Played>> all = new LinkedHashMap<>(FakeSteamData.profiles());
        all.putAll(TasteProfiles.generate(PER_GROUP, SEED, CATALOG));
        return all;
    }

    static List<Metrics> evaluate(Map<String, List<Played>> profiles) {
        return evaluate(profiles, id -> true);
    }

    static List<Metrics> evaluate(Map<String, List<Played>> profiles, Predicate<String> evaluated) {
        return List.of(
                RecommenderEvaluator.evaluate("SimilarScorer", SIMILAR, profiles, evaluated),
                RecommenderEvaluator.evaluate("Más populares", RecommenderEvaluator.MOST_POPULAR, profiles, evaluated));
    }

    /**
     * Solo los perfiles escritos a mano. Son 6, así que cada usuario mueve la cifra un 17 %: se imprime para el
     * README, pero no se exige nada (con tan pocos, ganar o perder es casi suerte).
     */
    @Test
    void steamFalso() {
        List<Metrics> rows = evaluate(FakeSteamData.profiles());
        System.out.println(RecommenderEvaluator.table("Steam falso (perfiles a mano)", rows));
        assertThat(rows.getFirst().users()).isEqualTo(6); // si cambia, hay que actualizar el README
    }

    /** Los 6 perfiles a mano más los generados por gustos: aquí sí tiene que ganar al baseline. */
    @Test
    void elRecomendadorGanaALosMasPopulares() {
        List<Metrics> rows = evaluate(fakeSteamPlusGenerated());
        System.out.println(RecommenderEvaluator.table(
                "Steam falso + %d perfiles generados (semilla %d)".formatted(PER_GROUP * TasteProfiles.GROUPS.size(), SEED),
                rows));
        Metrics similar = rows.get(0), popular = rows.get(1);
        assertThat(similar.users()).isGreaterThan(50);
        assertThat(similar.hitAtK()).as("Hit@10 frente a «más populares»").isGreaterThanOrEqualTo(popular.hitAtK());
        assertThat(similar.recallAtK()).as("Recall@10 frente a «más populares»").isGreaterThan(popular.recallAtK());
    }

    /**
     * Los 6 perfiles a mano, con los generados solo como vecinos. Lo oculto lo ha elegido una persona y no el
     * generador, así que es la cifra menos circular de las tres; también se imprime sin exigir nada.
     */
    @Test
    void perfilesAManoConVecinosGenerados() {
        Set<String> handMade = FakeSteamData.profiles().keySet();
        List<Metrics> rows = evaluate(fakeSteamPlusGenerated(), handMade::contains);
        System.out.println(RecommenderEvaluator.table("Perfiles a mano, con los generados como vecinos", rows));
        assertThat(rows.getFirst().users()).isEqualTo(6);
    }

    @Test
    void conLaMismaSemillaSaleLoMismo() {
        assertThat(evaluate(fakeSteamPlusGenerated())).isEqualTo(evaluate(fakeSteamPlusGenerated()));
    }
}
