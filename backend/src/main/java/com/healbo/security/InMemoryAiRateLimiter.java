package com.healbo.security;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class InMemoryAiRateLimiter implements AiRateLimiter {
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public InMemoryAiRateLimiter() {
        this(Clock.systemUTC());
    }

    InMemoryAiRateLimiter(Clock clock) {
        this.clock = clock;
    }

    @Override
    public synchronized boolean tryAcquire(String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        long now = clock.instant().getEpochSecond();
        Window window = windows.computeIfAbsent(userId, ignored -> new Window(now, 0));
        if (now - window.startedAtSecond >= 60) {
            window.startedAtSecond = now;
            window.count = 0;
        }
        if (window.count >= 20) {
            return false;
        }
        window.count++;
        return true;
    }

    private static final class Window {
        private long startedAtSecond;
        private int count;

        private Window(long startedAtSecond, int count) {
            this.startedAtSecond = startedAtSecond;
            this.count = count;
        }
    }
}
