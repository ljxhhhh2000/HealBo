package com.healbo.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
final class LoginAttempts {
    @Document("login_failures")
    record Failures(@Id String identifier, int count, @Indexed(expireAfter = "0s") Instant blockedUntil) {}

    private final LoginFailureRepository failures;
    private final Object[] locks = new Object[64];
    private final Clock clock;

    LoginAttempts(LoginFailureRepository failures, Clock clock) {
        this.failures = failures;
        this.clock = clock;
        java.util.Arrays.setAll(locks, index -> new Object());
    }

    Authentication authenticate(String identifier, Supplier<Authentication> verify) {
        if (!AccountRules.email(identifier) && !AccountRules.phone(identifier)) throw rejected();
        synchronized (locks[Math.floorMod(identifier.hashCode(), locks.length)]) {
            Instant now = clock.instant();
            Failures prior = failures.findById(identifier).orElse(null);
            if (prior != null && prior.blockedUntil() != null && now.isBefore(prior.blockedUntil())) throw rejected();
            try {
                Authentication result = verify.get();
                if (prior != null) failures.deleteById(identifier);
                return result;
            } catch (AuthenticationException ex) {
                int count = prior == null || prior.blockedUntil() != null ? 1 : prior.count() + 1;
                failures.save(new Failures(identifier, count,
                    count >= 5 ? clock.instant().plus(Duration.ofMinutes(10)) : null));
                throw rejected();
            }
        }
    }

    private ResponseStatusException rejected() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录失败，请检查账号和密码");
    }
}
