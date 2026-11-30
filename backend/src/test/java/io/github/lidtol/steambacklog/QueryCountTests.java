package io.github.lidtol.steambacklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.lidtol.steambacklog.dto.DurationDto;
import io.github.lidtol.steambacklog.dto.StatsResponse.TagHours;
import io.github.lidtol.steambacklog.model.OwnedGame;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.recommend.BacklogScorer;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.DuelResult;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Item;
import io.github.lidtol.steambacklog.recommend.BacklogScorer.Scored;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.service.DurationService;
import io.github.lidtol.steambacklog.service.EnrichmentService;
import io.github.lidtol.steambacklog.service.LibraryService;
import io.github.lidtol.steambacklog.service.RecommendationService;
import io.github.lidtol.steambacklog.service.StatsService;
import io.github.lidtol.steambacklog.service.StatusService;
import io.github.lidtol.steambacklog.steam.SteamSource;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Lo que recorre la biblioteca entera (el backlog, las estadísticas) carga del catálogo las etiquetas y las reseñas de
 * todos los juegos de una vez. Antes eran una o dos consultas por juego: con 500 juegos, cientos en cada petición.
 */
@SpringBootTest(properties = {"steam.api-key=", "spring.jpa.properties.hibernate.generate_statistics=true"})
@ActiveProfiles("offline")
class QueryCountTests {

    private static final String MEOW = "76561198000000001"; // 18 juegos
    private static final String NUEVO = "76561198000000005"; // 2 juegos

    @Autowired
    RecommendationService recommendations;

    @Autowired
    LibraryService libraries;

    @Autowired
    StatusService statuses;

    @Autowired
    DurationService durations;

    @Autowired
    DuelRepository duels;

    @Autowired
    SteamSource steam;

    @Autowired
    StatsService stats;

    @Autowired
    EnrichmentService enrichment;

    @Autowired
    EntityManagerFactory emf;

    @BeforeEach
    void bibliotecasConSusEtiquetas() {
        for (String id : List.of(MEOW, NUEVO)) {
            libraries.download(id, true);
            EnrichmentWait.untilDone(enrichment, id);
        }
    }

    private long queries(Runnable action) {
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        action.run();
        return stats.getPrepareStatementCount();
    }

    @Test
    void lasConsultasNoCrecenConLaBiblioteca() {
        long small = queries(() -> recommendations.backlog(NUEVO, 0, false));
        long big = queries(() -> recommendations.backlog(MEOW, 0, false));
        assertThat(big).isEqualTo(small);
    }

    /** Lo mismo que salía pidiendo las etiquetas y las reseñas juego a juego, como se hacía antes. */
    @Test
    void elResultadoEsElMismoQueJuegoAJuego() {
        List<OwnedGame> library = libraries.library(MEOW);
        Map<Long, Status> status = statuses.statuses(MEOW, library);
        Map<Long, DurationDto> duration = durations.estimate(library.stream().map(OwnedGame::getAppid).toList());
        List<Item> items = library.stream()
                .map(g -> new Item(g.getAppid(), g.getMinutes(), status.get(g.getAppid()),
                        steam.knownTags(String.valueOf(g.getAppid())).orElse(null),
                        steam.knownReviews(String.valueOf(g.getAppid())).orElse(null),
                        g.getLastPlayed(),
                        duration.containsKey(g.getAppid()) ? duration.get(g.getAppid()).hours() : null))
                .toList();
        List<DuelResult> results = duels.findBySteamid(MEOW).stream()
                .map(d -> new DuelResult(d.getWinner(), d.getLoser()))
                .toList();
        // con explore = 0 no interviene el azar
        List<Scored> expected = BacklogScorer.score(items, results, 0, false, Instant.now(), new Random());

        List<Scored> actual = recommendations.backlog(MEOW, 0, false);

        assertThat(items).anyMatch(i -> i.tags() != null).anyMatch(i -> i.reviews() != null); // hay algo que comparar
        assertThat(actual).extracting(Scored::appid).containsExactlyElementsOf(expected.stream().map(Scored::appid).toList());
        assertThat(actual).extracting(Scored::reasons).containsExactlyElementsOf(expected.stream().map(Scored::reasons).toList());
        // la afinidad depende de la hora (lo reciente pesa más): entre una llamada y otra pasan unos milisegundos
        for (int i = 0; i < actual.size(); i++) {
            assertThat(actual.get(i).affinity()).isCloseTo(expected.get(i).affinity(), within(1e-6));
        }
    }

    @Test
    void lasEstadisticasTampocoCrecenConLaBiblioteca() {
        long small = queries(() -> stats.stats(NUEVO));
        long big = queries(() -> stats.stats(MEOW));
        assertThat(big).isEqualTo(small);
    }

    /** Las horas por etiqueta, igual que pidiendo las etiquetas juego a juego. */
    @Test
    void lasHorasPorEtiquetaSonLasMismasQueJuegoAJuego() {
        Map<String, Long> minutes = new HashMap<>();
        Map<String, Integer> games = new HashMap<>();
        for (OwnedGame g : libraries.library(MEOW)) {
            if (g.getMinutes() <= 0) continue;
            for (String tag : steam.knownTags(String.valueOf(g.getAppid())).orElse(List.of())) {
                if (List.of("Singleplayer", "Multiplayer", "Indie", "Casual").contains(tag)) continue;
                minutes.merge(tag, g.getMinutes(), Long::sum);
                games.merge(tag, 1, Integer::sum);
            }
        }

        List<TagHours> actual = stats.stats(MEOW).hoursByTag();

        assertThat(actual).isNotEmpty();
        for (TagHours t : actual) {
            assertThat(t.hours()).as(t.tag()).isEqualTo(Math.round(minutes.get(t.tag()) / 6.0) / 10.0);
            assertThat(t.games()).as(t.tag()).isEqualTo(games.get(t.tag()));
        }
        // son las que más horas suman: ninguna de las que se quedan fuera tiene más que la última
        long last = minutes.get(actual.getLast().tag());
        minutes.keySet().removeAll(actual.stream().map(TagHours::tag).toList());
        assertThat(minutes.values()).allMatch(m -> m <= last);
    }
}
