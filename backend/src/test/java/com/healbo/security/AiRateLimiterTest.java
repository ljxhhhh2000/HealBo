package com.healbo.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class AiRateLimiterTest {
    @Test
    void allowsTwentyRequestsAndDeniesTwentyFirstPerPatient() {
        AiRateLimiter limiter = new InMemoryAiRateLimiter(Clock.fixed(
            Instant.parse("2026-11-26T10:00:00Z"), ZoneId.of("UTC")));

        for (int i = 0; i < 20; i++) {
            assertThat(limiter.tryAcquire("patient-1")).isTrue();
        }
        assertThat(limiter.tryAcquire("patient-1")).isFalse();
        assertThat(limiter.tryAcquire("patient-2")).isTrue();
    }

    @Test
    void resetsPatientWindowAfterOneMinute() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-26T10:00:00Z"));
        AiRateLimiter limiter = new InMemoryAiRateLimiter(clock);
        for (int i = 0; i < 20; i++) {
            assertThat(limiter.tryAcquire("patient-1")).isTrue();
        }

        clock.advanceSeconds(60);

        assertThat(limiter.tryAcquire("patient-1")).isTrue();
    }

    @Test
    void keepsPatientWindowClosedUntilSixtySecondsElapse() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-26T10:00:00Z"));
        AiRateLimiter limiter = new InMemoryAiRateLimiter(clock);
        for (int i = 0; i < 20; i++) {
            assertThat(limiter.tryAcquire("patient-1")).isTrue();
        }

        clock.advanceSeconds(59);
        assertThat(limiter.tryAcquire("patient-1")).isFalse();
        clock.advanceSeconds(1);
        assertThat(limiter.tryAcquire("patient-1")).isTrue();
    }

    @Test
    void failsClosedForMissingUserIdentity() {
        AiRateLimiter limiter = new InMemoryAiRateLimiter(Clock.systemUTC());

        assertThat(limiter.tryAcquire(null)).isFalse();
        assertThat(limiter.tryAcquire(" ")).isFalse();
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advanceSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
