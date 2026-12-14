package io.github.lidtol.steambacklog.service;

import io.github.lidtol.steambacklog.dto.ChallengeDto;
import io.github.lidtol.steambacklog.model.Challenge;
import io.github.lidtol.steambacklog.model.ChallengeKind;
import io.github.lidtol.steambacklog.model.LibrarySnapshot;
import io.github.lidtol.steambacklog.repository.ChallengeRepository;
import io.github.lidtol.steambacklog.repository.LibrarySnapshotRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retos personales del mes en curso. El progreso sale de las fotos diarias ({@link StatsService#saveToday}): se compara
 * la última foto del mes con la de partida, que es la última de antes de que empezara el mes o, si no la hay (la
 * cuenta es nueva), la primera del mes. Así no hay que guardar nada más que el objetivo.
 */
@Service
public class ChallengeService {

    private final ChallengeRepository challenges;
    private final LibrarySnapshotRepository snapshots;
    private final ProfileRepository profiles;
    private final Clock clock;

    @Autowired
    ChallengeService(ChallengeRepository challenges, LibrarySnapshotRepository snapshots, ProfileRepository profiles) {
        this(challenges, snapshots, profiles, Clock.systemDefaultZone());
    }

    ChallengeService(ChallengeRepository challenges, LibrarySnapshotRepository snapshots, ProfileRepository profiles,
                     Clock clock) {
        this.challenges = challenges;
        this.snapshots = snapshots;
        this.profiles = profiles;
        this.clock = clock;
    }

    /** Los retos de este mes con su progreso, en el orden en que se crearon. */
    @Transactional(readOnly = true)
    public List<ChallengeDto> current(String steamid) {
        YearMonth month = YearMonth.now(clock);
        List<Challenge> list = challenges.findBySteamidAndMonthOrderById(steamid, month.toString());
        if (list.isEmpty()) return List.of();
        LocalDate first = month.atDay(1);
        List<LibrarySnapshot> inMonth =
                snapshots.findBySteamidAndTakenOnBetweenOrderByTakenOn(steamid, first, month.atEndOfMonth());
        Optional<LibrarySnapshot> before = snapshots.findFirstBySteamidAndTakenOnLessThanOrderByTakenOnDesc(steamid, first);
        LibrarySnapshot from = before.orElse(inMonth.isEmpty() ? null : inMonth.getFirst());
        LibrarySnapshot to = inMonth.isEmpty() ? null : inMonth.getLast();
        return list.stream().map(c -> {
            int progress = from == null || to == null ? 0 : progress(c.getKind(), from, to);
            return new ChallengeDto(month.toString(), c.getKind().value(), c.getKind().label(c.getTarget()),
                    c.getTarget(), progress, progress >= c.getTarget());
        }).toList();
    }

    /** Lo conseguido entre dos fotos. Nunca negativo: si el backlog crece porque compras juegos, no se resta. */
    static int progress(ChallengeKind kind, LibrarySnapshot from, LibrarySnapshot to) {
        long delta = switch (kind) {
            case PASAR -> to.getPasado() - from.getPasado();
            case HORAS -> (to.getMinutes() - from.getMinutes()) / 60;
            case REDUCIR -> from.backlog() - to.backlog();
        };
        return (int) Math.max(0, delta);
    }

    /** Crea el reto de este tipo para este mes o, si ya lo había, le cambia el objetivo. */
    @Transactional
    public List<ChallengeDto> set(String steamid, ChallengeKind kind, int target) {
        profiles.ensure(steamid);
        String month = YearMonth.now(clock).toString();
        challenges.findBySteamidAndMonthAndKind(steamid, month, kind.value())
                .ifPresentOrElse(c -> c.setTarget(target),
                        () -> challenges.save(new Challenge(steamid, month, kind, target)));
        return current(steamid);
    }

    /** Quita el reto de este tipo de este mes (si no lo había, no pasa nada). */
    @Transactional
    public void remove(String steamid, ChallengeKind kind) {
        challenges.deleteOne(steamid, YearMonth.now(clock).toString(), kind.value());
    }
}
