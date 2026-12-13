package io.github.lidtol.steambacklog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.lidtol.steambacklog.exception.ConflictException;
import io.github.lidtol.steambacklog.exception.InvalidDataException;
import io.github.lidtol.steambacklog.exception.NotFoundException;
import io.github.lidtol.steambacklog.model.Duel;
import io.github.lidtol.steambacklog.model.GameStatus;
import io.github.lidtol.steambacklog.model.Status;
import io.github.lidtol.steambacklog.repository.DuelRepository;
import io.github.lidtol.steambacklog.repository.EndlessDismissedRepository;
import io.github.lidtol.steambacklog.repository.GameStatusRepository;
import io.github.lidtol.steambacklog.repository.OwnedGameRepository;
import io.github.lidtol.steambacklog.repository.ProfileRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Las reglas de {@link StateService} sin Spring ni base de datos: los repositorios son mocks de Mockito y el servicio
 * se crea con {@code new}, como haría Spring con su constructor. Cada test arranca en milisegundos y solo puede fallar
 * por la regla que prueba, no por la base de datos ni por la configuración.
 *
 * <p>Los mismos casos, de punta a punta por HTTP y con la base de verdad, están en {@code ValidationTests}.
 */
class StateServiceTest {

    private static final String ME = "76561198000000001";

    private GameStatusRepository statuses;
    private DuelRepository duels;
    private ProfileRepository profiles;
    private OwnedGameRepository owned;
    private StateService service;

    @BeforeEach
    void setUp() {
        statuses = mock(GameStatusRepository.class);
        duels = mock(DuelRepository.class);
        profiles = mock(ProfileRepository.class);
        owned = mock(OwnedGameRepository.class);
        service = new StateService(statuses, duels, profiles, mock(EndlessDismissedRepository.class), owned);
    }

    @Test
    void unEstadoNuevoDeUnJuegoPropioSeGuarda() {
        when(owned.existsBySteamidAndAppid(ME, 620)).thenReturn(true);
        when(statuses.findBySteamidAndAppid(ME, 620)).thenReturn(Optional.empty());

        assertThat(service.setStatus(ME, 620, "pasado")).isEqualTo("pasado");

        verify(profiles).ensure(ME); // el perfil antes que el estado: clave foránea
        verify(statuses).save(any(GameStatus.class));
    }

    /** Si ya tenía uno, se cambia la entidad gestionada y no se guarda otra fila (dirty checking). */
    @Test
    void cambiarUnEstadoQueYaExisteNoCreaOtraFila() {
        GameStatus existing = new GameStatus(ME, 620, Status.from("jugando").orElseThrow());
        when(owned.existsBySteamidAndAppid(ME, 620)).thenReturn(true);
        when(statuses.findBySteamidAndAppid(ME, 620)).thenReturn(Optional.of(existing));

        service.setStatus(ME, 620, "pasado");

        assertThat(existing.getStatus().value()).isEqualTo("pasado");
        verify(statuses, never()).save(any());
    }

    /** Vacío borra, y se deja hacer con cualquier juego: solo quita algo suyo. */
    @Test
    void unEstadoVacioBorraSinComprobarLaBiblioteca() {
        GameStatus existing = new GameStatus(ME, 620, Status.from("pasado").orElseThrow());
        when(statuses.findBySteamidAndAppid(ME, 620)).thenReturn(Optional.of(existing));

        assertThat(service.setStatus(ME, 620, "")).isEmpty();

        verify(statuses).delete(existing);
        verifyNoInteractions(owned, profiles);
    }

    @Test
    void unEstadoInventadoDaInvalidDataException() {
        assertThatThrownBy(() -> service.setStatus(ME, 620, "regular"))
                .isInstanceOf(InvalidDataException.class)
                .hasMessage("Estado no válido: regular");
        verify(statuses, never()).save(any());
    }

    @Test
    void unJuegoQueNoEsSuyoDaNotFoundException() {
        when(owned.existsBySteamidAndAppid(ME, 730)).thenReturn(false);
        when(owned.existsBySteamid(ME)).thenReturn(true);

        assertThatThrownBy(() -> service.setStatus(ME, 730, "pasado"))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Ese juego no está en tu biblioteca.");
        verify(statuses, never()).save(any());
    }

    /** Sin biblioteca guardada no se sabe qué juegos son suyos: es un conflicto con el estado, no un 404. */
    @Test
    void sinBibliotecaGuardadaDaConflictException() {
        when(owned.existsBySteamidAndAppid(anyString(), anyLong())).thenReturn(false);
        when(owned.existsBySteamid(ME)).thenReturn(false);

        assertThatThrownBy(() -> service.setStatus(ME, 620, "pasado"))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Carga tu biblioteca antes de guardar cambios.");
    }

    /** El ganador tiene que ser uno de los dos: se rechaza antes de tocar la base de datos. */
    @Test
    void unDueloConUnGanadorAjenoDaInvalidDataException() {
        assertThatThrownBy(() -> service.saveDuel(ME, 620, 413150, 730))
                .isInstanceOf(InvalidDataException.class);
        verifyNoInteractions(owned, profiles, duels);
    }

    @Test
    void unDueloNuevoDevuelveTrue() {
        when(owned.countBySteamidAndAppidIn(anyString(), anyCollection())).thenReturn(2L);
        when(duels.findBySteamidAndAppAAndAppB(ME, 620, 413150)).thenReturn(Optional.empty());

        // da igual el orden en que lleguen: se guarda con el appid menor primero
        assertThat(service.saveDuel(ME, 413150, 620, 620)).isTrue();
        verify(duels).save(any(Duel.class));
    }

    @Test
    void responderOtraVezUnDueloLoActualizaYDevuelveFalse() {
        Duel old = new Duel(ME, 620, 413150, 620);
        when(owned.countBySteamidAndAppidIn(anyString(), anyCollection())).thenReturn(2L);
        when(duels.findBySteamidAndAppAAndAppB(ME, 620, 413150)).thenReturn(Optional.of(old));

        assertThat(service.saveDuel(ME, 620, 413150, 413150)).isFalse();
        assertThat(old.getWinner()).isEqualTo(413150);
    }

    /** Dos peticiones a la vez con el mismo duelo: la segunda choca con la restricción única y no es un error. */
    @Test
    void unDueloGuardadoALaVezPorOtraPeticionNoEsUnError() {
        when(owned.countBySteamidAndAppidIn(anyString(), anyCollection())).thenReturn(2L);
        when(duels.findBySteamidAndAppAAndAppB(ME, 620, 413150)).thenReturn(Optional.empty());
        when(duels.save(any(Duel.class))).thenThrow(new DataIntegrityViolationException("uk_duel"));

        assertThat(service.saveDuel(ME, 620, 413150, 620)).isFalse();
    }
}
