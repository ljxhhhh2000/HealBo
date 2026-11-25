package com.healbo.security;

public interface AiRateLimiter {
    boolean tryAcquire(String userId);
}
