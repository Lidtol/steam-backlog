package io.github.lidtol.steambacklog.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.recommend.ContentScorer.Candidate;
import io.github.lidtol.steambacklog.recommend.FakeSteamData.CatalogGame;
import io.github.lidtol.steambacklog.recommend.RecommenderEvaluator.Metrics;
import io.github.lidtol.steambacklog.recommend.RecommenderEvaluator.Recommender;
import io.github.lidtol.steambacklog.recommend.SimilarScorer.Played;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * «¿Cómo sé que funciona?»: el recomendador de «¿Qué juegos me recomiendas?» (el híbrido) contra el colaborativo solo
 * y el baseline «más populares», con {@link RecommenderEvaluator}. Imprime las tablas que van en el README.
 * <p>
 * Todo es determinista: ni SimilarScorer ni ContentScorer tienen azar (el {@code explore} solo existe en el backlog)
 * y los perfiles generados salen de una semilla fija. Si cambian las cifras es porque ha cambiado el algoritmo o los
 * datos.
 */
class RecommenderEvaluationTest {

    static final long SEED = 2026;
    static final int PER_GROUP = 10;
    /** Perfiles generados por grupo en la población pequeña (la del arranque en frío). */
    static final int SMALL_PER_GROUP = 2;

    static final Map<Long, CatalogGame> CATALOG = FakeSteamData.catalog();
    /** En el catálogo falso todo es un juego y todos tienen más de 500 reseñas: todos son candidatos del contenido. */
    static final List<Candidate> CANDIDATES = CATALOG.values().stream()
            .map(g -> new Candidate(g.appid(), g.name(), g.tags()))
            .toList();
    /** El evaluador no sabe cuándo se jugó cada juego: con la última partida a 0, la fecha da igual. */
    static final Instant NOW = Instant.parse("2026-11-24T00:00:00Z");
    /** Con menos vecinos que esto, un perfil cuenta como «con pocos vecinos» (es la K del híbrido). */
    static final int FEW_NEIGHBORS = (int) HybridScorer.K;

    static List<String> tags(long appid) {
        return CATALOG.containsKey(appid) ? CATALOG.get(appid).tags() : List.of();
    }

    /**
     * SimilarScorer tal como lo llama RecommendationService: el IDF contado sobre todos los perfiles, pero solo los
     * que comparten al menos {@link SimilarScorer#MIN_COMMON_GAMES} juegos jugados como posibles vecinos (lo que en
     * el servidor hace la consulta de OwnedGameRepository), y las etiquetas del catálogo para el MMR. No hay juegos
     * abandonados ni estados de los vecinos (el evaluador solo ve horas) y en el catálogo falso todo es un juego.
     */
    static final Recommender SIMILAR = (mine, others, k) -> similar(SimilarScorer.MIN_COMMON_GAMES).recommend(mine, others, k);

    static Recommender similar(int minCommon) {
        return (mine, others, k) -> collab(mine, others, minCommon, k).games().stream()
                .map(SimilarScorer.Suggestion::appid).toList();
    }

    /**
     * El híbrido tal como lo llama RecommendationService: el colaborativo de arriba y ContentScorer sobre todo el
     * catálogo, {@link HybridScorer#POOL} veces más resultados de cada uno, y la mezcla con esta {@code k}.
     */
    static Recommender hybrid(double k) {
        return (mine, others, n) -> {
            SimilarScorer.Result collab = collab(mine, others, SimilarScorer.MIN_COMMON_GAMES, n * HybridScorer.POOL);
            List<TasteProfile.Game> games = mine.stream()
                    .map(p -> new TasteProfile.Game(p.appid(), p.minutes(), null, 0))
                    .toList();
            List<ContentScorer.Match> content = ContentScorer.recommend(games, RecommenderEvaluationTest::tags,
                    CANDIDATES, NOW, n * HybridScorer.POOL);
            List<Played> liked = mine.stream().filter(p -> p.minutes() > 0).toList();
            return HybridScorer.mix(collab, content, liked, RecommenderEvaluationTest::tags, k, n).games().stream()
                    .map(HybridScorer.Suggestion::appid).toList();
        };
    }

    static final Recommender HYBRID = hybrid(HybridScorer.K);

    /** Solo los perfiles que comparten con {@code mine} al menos {@code minCommon} juegos jugados pueden ser vecinos. */
    static SimilarScorer.Result collab(List<Played> mine, Map<String, List<Played>> others, int minCommon, int limit) {
        Set<Long> played = new HashSet<>();
        mine.stream().filter(p -> p.minutes() > 0).forEach(p -> played.add(p.appid()));
        Map<String, List<Played>> sharing = new LinkedHashMap<>();
        others.forEach((id, games) -> {
            if (games.stream().filter(p -> p.minutes() > 0 && played.contains(p.appid())).count() >= minCommon) {
                sharing.put(id, games);
            }
        });
        return SimilarScorer.recommend(mine, Set.of(), sharing, SimilarScorer.Popularity.of(mine, others),
                appid -> true, RecommenderEvaluationTest::tags, limit);
    }

    /**
     * Perfiles que, con sus juegos más jugados ocultos (como los ve el evaluador), tienen menos de
     * {@link #FEW_NEIGHBORS} vecinos: los del arranque en frío, que es lo que tiene que arreglar el híbrido.
     */
    static Set<String> fewNeighbors(Map<String, List<Played>> profiles) {
        Set<String> out = new HashSet<>();
        profiles.forEach((id, library) -> {
            Set<Long> hidden = RecommenderEvaluator.hidden(library);
            List<Played> mine = library.stream().filter(p -> !hidden.contains(p.appid())).toList();
            Map<String, List<Played>> others = new LinkedHashMap<>(profiles);
            others.remove(id);
            if (collab(mine, others, SimilarScorer.MIN_COMMON_GAMES, RecommenderEvaluator.K).neighbors() < FEW_NEIGHBORS) {
                out.add(id);
            }
        });
        return out;
    }

    static Map<String, List<Played>> fakeSteamPlusGenerated() {
        return population(PER_GROUP);
    }

    /** Los perfiles a mano más {@code perGroup} generados por grupo de gustos. */
    static Map<String, List<Played>> population(int perGroup) {
        Map<String, List<Played>> all = new LinkedHashMap<>(FakeSteamData.profiles());
        all.putAll(TasteProfiles.generate(perGroup, SEED, CATALOG));
        return all;
    }

    static List<Metrics> evaluate(Map<String, List<Played>> profiles) {
        return evaluate(profiles, id -> true);
    }

    static List<Metrics> evaluate(Map<String, List<Played>> profiles, Predicate<String> evaluated) {
        return List.of(
                RecommenderEvaluator.evaluate("Híbrido", HYBRID, profiles, evaluated),
                RecommenderEvaluator.evaluate("SimilarScorer (solo colaborativo)", SIMILAR, profiles, evaluated),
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
        Metrics hybrid = rows.get(0), similar = rows.get(1), popular = rows.get(2);
        assertThat(hybrid.users()).isGreaterThan(50);
        assertThat(hybrid.hitAtK()).as("Hit@10 frente a «más populares»").isGreaterThanOrEqualTo(popular.hitAtK());
        assertThat(hybrid.recallAtK()).as("Recall@10 frente a «más populares»").isGreaterThan(popular.recallAtK());
        assertThat(hybrid.hitAtK()).as("Hit@10 frente al colaborativo solo").isGreaterThanOrEqualTo(similar.hitAtK());
        assertThat(hybrid.recallAtK()).as("Recall@10 frente al colaborativo solo").isGreaterThanOrEqualTo(similar.recallAtK());
    }

    /**
     * Lo que justifica el híbrido: los perfiles con menos de {@link #FEW_NEIGHBORS} vecinos. Con los 60 generados
     * casi nadie tiene tan pocos, así que se mide en una población pequeña (los perfiles a mano más 2 por grupo), que
     * es como está la base de datos cuando la app empieza a usarse. Aquí tiene que mejorar al colaborativo solo.
     */
    @Test
    void conPocosVecinosElHibridoMejora() {
        Map<String, List<Played>> small = population(SMALL_PER_GROUP);
        Set<String> few = fewNeighbors(small);
        List<Metrics> rows = evaluate(small, few::contains);
        System.out.println(RecommenderEvaluator.table("Perfiles con menos de %d vecinos (a mano + %d generados)"
                .formatted(FEW_NEIGHBORS, SMALL_PER_GROUP * TasteProfiles.GROUPS.size()), rows));
        Metrics hybrid = rows.get(0), similar = rows.get(1);
        assertThat(hybrid.users()).isGreaterThanOrEqualTo(5);
        assertThat(hybrid.hitAtK()).as("Hit@10 frente al colaborativo solo").isGreaterThan(similar.hitAtK());
        assertThat(hybrid.recallAtK()).as("Recall@10 frente al colaborativo solo").isGreaterThan(similar.recallAtK());
    }

    /** Cómo cambian las cifras con la K de la mezcla, para el README (no se exige nada: la K se eligió con esto). */
    @Test
    void segunLaK() {
        Map<String, List<Played>> all = fakeSteamPlusGenerated();
        Map<String, List<Played>> small = population(SMALL_PER_GROUP);
        Set<String> handMade = FakeSteamData.profiles().keySet(), few = fewNeighbors(small);
        StringBuilder out = new StringBuilder("\nHit@10 / Recall@10 del híbrido según la K\n\n")
                .append("| K | Steam falso | A mano + generados de vecinos | Todos | Pocos vecinos (población pequeña) |\n")
                .append("|---:|---:|---:|---:|---:|\n");
        for (double k : new double[] {1, 3, 5, 10, 20}) {
            Recommender r = hybrid(k);
            out.append("| %s | %s | %s | %s | %s |%n".formatted((int) k,
                    cell(RecommenderEvaluator.evaluate("", r, FakeSteamData.profiles())),
                    cell(RecommenderEvaluator.evaluate("", r, all, handMade::contains)),
                    cell(RecommenderEvaluator.evaluate("", r, all)),
                    cell(RecommenderEvaluator.evaluate("", r, small, few::contains))));
        }
        System.out.println(out);
    }

    /** Cómo cambia la ventaja del híbrido con el número de perfiles: con pocos, el colaborativo tiene menos vecinos. */
    @Test
    void segunCuantosPerfilesHay() {
        StringBuilder out = new StringBuilder("\nHit@10 / Recall@10 según cuántos perfiles generados hay\n\n")
                .append("| Generados | Perfiles evaluados | Híbrido | SimilarScorer | Con < %d vecinos | Híbrido | SimilarScorer |\n"
                        .formatted(FEW_NEIGHBORS))
                .append("|---:|---:|---:|---:|---:|---:|---:|\n");
        for (int perGroup : new int[] {0, 1, 2, 3, 5, PER_GROUP}) {
            Map<String, List<Played>> all = population(perGroup);
            Set<String> few = fewNeighbors(all);
            Metrics hybrid = RecommenderEvaluator.evaluate("", HYBRID, all);
            Metrics fewHybrid = RecommenderEvaluator.evaluate("", HYBRID, all, few::contains);
            out.append("| %d | %d | %s | %s | %d | %s | %s |%n".formatted(perGroup * TasteProfiles.GROUPS.size(),
                    hybrid.users(), cell(hybrid), cell(RecommenderEvaluator.evaluate("", SIMILAR, all)),
                    fewHybrid.users(), cell(fewHybrid), cell(RecommenderEvaluator.evaluate("", SIMILAR, all, few::contains))));
        }
        System.out.println(out);
    }

    private static String cell(Metrics m) {
        return String.format(Locale.ROOT, "%.3f / %.3f", m.hitAtK(), m.recallAtK());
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
