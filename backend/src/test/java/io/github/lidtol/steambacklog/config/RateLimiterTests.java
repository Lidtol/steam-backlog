package io.github.lidtol.steambacklog.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.lidtol.steambacklog.config.RateLimitProperties.Limit;
import io.github.lidtol.steambacklog.config.RateLimiter.Group;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** El cubo de fichas sin Spring ni esperas: el reloj avanza cuando lo dice el test. */
class RateLimiterTests {

    /** 3 seguidas en STEAM (una ficha cada 20 s) y 100 en GENERAL. */
    private static final RateLimitProperties LIMITS = new RateLimitProperties(
            new Limit(3, Duration.ofMinutes(1)), new Limit(100, Duration.ofMinutes(1)));

    private final TestClock clock = new TestClock();
    private final RateLimiter limiter = new RateLimiter(LIMITS, clock);

    @Test
    void dejaPasarLaRafagaYLuegoDiceCuantoEsperar() {
        for (int i = 0; i < 3; i++) assertThat(limiter.tryConsume(Group.STEAM, "1.1.1.1")).isZero();

        assertThat(limiter.tryConsume(Group.STEAM, "1.1.1.1")).isEqualTo(20);
        clock.advance(Duration.ofSeconds(15));
        assertThat(limiter.tryConsume(Group.STEAM, "1.1.1.1")).isEqualTo(5);
    }

    @Test
    void elCupoSeRecuperaConElTiempo() {
        for (int i = 0; i < 3; i++) limiter.tryConsume(Group.STEAM, "1.1.1.1");

        clock.advance(Duration.ofSeconds(20));
        assertThat(limiter.tryConsume(Group.STEAM, "1.1.1.1")).isZero();
        assertThat(limiter.tryConsume(Group.STEAM, "1.1.1.1")).isPositive();
    }

    @Test
    void cadaIpYCadaGrupoTienenSuPropioCupo() {
        for (int i = 0; i < 3; i++) limiter.tryConsume(Group.STEAM, "1.1.1.1");

        assertThat(limiter.tryConsume(Group.STEAM, "2.2.2.2")).isZero();
        assertThat(limiter.tryConsume(Group.GENERAL, "1.1.1.1")).isZero();
    }

    @Test
    void laLimpiezaBorraLosCubosLlenosYDejaLosQueEstanGastados() {
        limiter.tryConsume(Group.STEAM, "1.1.1.1");
        clock.advance(Duration.ofSeconds(30));
        limiter.tryConsume(Group.STEAM, "2.2.2.2");
        assertThat(limiter.size()).isEqualTo(2);

        // a los 30 s el primero ya se ha rellenado; el segundo aún no
        clock.advance(Duration.ofSeconds(1));
        limiter.cleanUp();
        assertThat(limiter.size()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(1));
        limiter.cleanUp();
        assertThat(limiter.size()).isZero();
    }

    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2026-11-26T10:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
