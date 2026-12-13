package io.github.lidtol.steambacklog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.lidtol.steambacklog.dto.ChallengeDto;
import io.github.lidtol.steambacklog.model.Challenge;
import io.github.lidtol.steambacklog.model.ChallengeKind;
import io.github.lidtol.steambacklog.model.LibrarySnapshot;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.repository.ChallengeRepository;
import io.github.lidtol.steambacklog.repository.LibrarySnapshotRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El progreso de los retos con fotos inventadas y el reloj parado el 20 de marzo de 2026. */
class ChallengeServiceTest {

    private static final String ME = "76561198000000001";
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 20);
    private static final LocalDate MARCH_1 = LocalDate.of(2026, 3, 1);

    private ChallengeRepository challenges;
    private LibrarySnapshotRepository snapshots;
    private ChallengeService service;

    @BeforeEach
    void setUp() {
        challenges = mock(ChallengeRepository.class);
        snapshots = mock(LibrarySnapshotRepository.class);
        ZoneId zone = ZoneId.of("Europe/Madrid");
        Clock clock = Clock.fixed(TODAY.atStartOfDay(zone).plusHours(12).toInstant(), zone);
        service = new ChallengeService(challenges, snapshots, mock(ProfileRepository.class), clock);
    }

    private static LibrarySnapshot snap(LocalDate day, int sinTocar, int pasado, long hours) {
        LibrarySnapshot s = new LibrarySnapshot(ME, day);
        s.update(Map.of(Status.SIN_TOCAR, sinTocar, Status.PENDIENTE, 2, Status.PASADO, pasado), hours * 60);
        return s;
    }

    private void challengesOfMarch(Challenge... list) {
        when(challenges.findBySteamidAndMonthOrderById(ME, "2026-03")).thenReturn(List.of(list));
    }

    @Test
    void elProgresoSeCuentaDesdeLaUltimaFotoDeAntesDelMes() {
        challengesOfMarch(new Challenge(ME, "2026-03", ChallengeKind.PASAR, 3),
                new Challenge(ME, "2026-03", ChallengeKind.HORAS, 20),
                new Challenge(ME, "2026-03", ChallengeKind.REDUCIR, 5));
        when(snapshots.findFirstBySteamidAndTakenOnLessThanOrderByTakenOnDesc(ME, MARCH_1))
                .thenReturn(Optional.of(snap(LocalDate.of(2026, 2, 27), 30, 10, 100)));
        when(snapshots.findBySteamidAndTakenOnBetweenOrderByTakenOn(ME, MARCH_1, LocalDate.of(2026, 3, 31)))
                .thenReturn(List.of(snap(LocalDate.of(2026, 3, 2), 29, 11, 104),
                        snap(LocalDate.of(2026, 3, 19), 24, 14, 121)));

        List<ChallengeDto> list = service.current(ME);

        assertThat(list).extracting(ChallengeDto::kind).containsExactly("pasar", "horas", "reducir");
        assertThat(list).extracting(ChallengeDto::progress).containsExactly(4, 21, 6);
        assertThat(list).allMatch(ChallengeDto::done);
        assertThat(list.getFirst().label()).isEqualTo("Pasar 3 juegos");
        assertThat(list.getFirst().month()).isEqualTo("2026-03");
    }

    @Test
    void siLaCuentaEsNuevaSeEmpiezaPorLaPrimeraFotoDelMes() {
        challengesOfMarch(new Challenge(ME, "2026-03", ChallengeKind.PASAR, 3));
        when(snapshots.findFirstBySteamidAndTakenOnLessThanOrderByTakenOnDesc(ME, MARCH_1)).thenReturn(Optional.empty());
        when(snapshots.findBySteamidAndTakenOnBetweenOrderByTakenOn(any(), any(), any()))
                .thenReturn(List.of(snap(LocalDate.of(2026, 3, 10), 20, 5, 50), snap(TODAY, 20, 6, 50)));

        ChallengeDto c = service.current(ME).getFirst();

        assertThat(c.progress()).isEqualTo(1);
        assertThat(c.done()).isFalse();
    }

    @Test
    void sinFotosDelMesElProgresoEsCero() {
        challengesOfMarch(new Challenge(ME, "2026-03", ChallengeKind.HORAS, 1));
        when(snapshots.findFirstBySteamidAndTakenOnLessThanOrderByTakenOnDesc(ME, MARCH_1))
                .thenReturn(Optional.of(snap(LocalDate.of(2026, 2, 27), 30, 10, 100)));
        when(snapshots.findBySteamidAndTakenOnBetweenOrderByTakenOn(any(), any(), any())).thenReturn(List.of());

        ChallengeDto c = service.current(ME).getFirst();

        assertThat(c.progress()).isZero();
        assertThat(c.label()).isEqualTo("Jugar 1 hora");
    }

    @Test
    void comprarJuegosNoRestaProgreso() {
        LibrarySnapshot from = snap(LocalDate.of(2026, 2, 27), 30, 10, 100);
        LibrarySnapshot to = snap(TODAY, 40, 10, 100); // diez juegos nuevos sin tocar
        assertThat(ChallengeService.progress(ChallengeKind.REDUCIR, from, to)).isZero();
    }

    @Test
    void sinRetosNoSeMiranLasFotos() {
        challengesOfMarch();
        assertThat(service.current(ME)).isEmpty();
        verify(snapshots, never()).findBySteamidAndTakenOnBetweenOrderByTakenOn(any(), any(), any());
    }

    @Test
    void unRetoQueYaExisteSoloCambiaDeObjetivo() {
        Challenge existing = new Challenge(ME, "2026-03", ChallengeKind.PASAR, 3);
        when(challenges.findBySteamidAndMonthAndKind(ME, "2026-03", "pasar")).thenReturn(Optional.of(existing));
        challengesOfMarch();

        service.set(ME, ChallengeKind.PASAR, 5);

        assertThat(existing.getTarget()).isEqualTo(5);
        verify(challenges, never()).save(any());
    }
}
