package com.healbo.identity;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

class LoginAttemptsTest {
    @Test
    void fifthFailureBlocksOnlyExactIdentifierForTenMinutes() {
        Clock clock = mock(Clock.class);
        AtomicLong now = new AtomicLong(100);
        when(clock.instant()).thenAnswer(call -> java.time.Instant.ofEpochMilli(now.get()));
        LoginFailureRepository repository = mock(LoginFailureRepository.class);
        var saved = new java.util.HashMap<String, LoginAttempts.Failures>();
        when(repository.findById(anyString())).thenAnswer(call ->
            java.util.Optional.ofNullable(saved.get(call.<String>getArgument(0))));
        when(repository.save(any(LoginAttempts.Failures.class))).thenAnswer(call -> {
            LoginAttempts.Failures value = call.getArgument(0);
            saved.put(value.identifier(), value);
            return value;
        });
        LoginAttempts attempts = new LoginAttempts(repository, clock);
        Supplier<Authentication> wrong = () -> { throw new BadCredentialsException("wrong"); };
        String email = "Tester@example.com";
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> attempts.authenticate(email, wrong)).isInstanceOf(ResponseStatusException.class);
        }
        Authentication ok = mock(Authentication.class);
        assertThat(attempts.authenticate("tester@example.com", () -> ok)).isSameAs(ok);
        now.addAndGet(599999);
        assertThatThrownBy(() -> attempts.authenticate(email, () -> ok)).isInstanceOf(ResponseStatusException.class);
        now.incrementAndGet();
        assertThat(attempts.authenticate(email, () -> ok)).isSameAs(ok);
    }
}
