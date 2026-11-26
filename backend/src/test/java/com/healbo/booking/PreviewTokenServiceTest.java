package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class PreviewTokenServiceTest {
    private final PreviewTokenService service = new PreviewTokenService(
        "test-secret",
        Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneOffset.UTC)
    );

    @Test
    void roundTripsPatientAndSchedule() {
        String token = service.issue("patient-1", 42L);
        var preview = service.parse(token);

        assertThat(preview.patientId()).isEqualTo("patient-1");
        assertThat(preview.scheduleId()).isEqualTo(42L);
        assertThat(preview.expiresAt()).isEqualTo(Instant.parse("2026-11-24T10:10:00Z"));
    }

    @Test
    void rejectsTamperedToken() {
        String token = service.issue("patient-1", 42L);

        assertThatThrownBy(() -> service.parse(token + "x"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("签名");
    }

    @Test
    void rejectsExpiredToken() {
        String token = service.issue("patient-1", 42L);
        PreviewTokenService later = new PreviewTokenService(
            "test-secret",
            Clock.fixed(Instant.parse("2026-11-24T10:11:00Z"), ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> later.parse(token))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("过期");
    }

    @Test
    void rejectsTokenAtExactExpiryBoundary() {
        String token = service.issue("patient-1", 42L);
        PreviewTokenService atExpiry = new PreviewTokenService(
            "test-secret",
            Clock.fixed(Instant.parse("2026-11-24T10:10:00Z"), ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> atExpiry.parse(token))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("过期");
    }

    @Test
    void acceptsTokenOneSecondBeforeExpiry() {
        String token = service.issue("patient-1", 42L);
        PreviewTokenService beforeExpiry = new PreviewTokenService(
            "test-secret",
            Clock.fixed(Instant.parse("2026-11-24T10:09:59Z"), ZoneOffset.UTC)
        );

        assertThat(beforeExpiry.parse(token).scheduleId()).isEqualTo(42L);
    }

    @Test
    void rejectsMalformedToken() {
        assertThatThrownBy(() -> service.parse("not-a-token"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsTokenIssuedWithAnotherSecret() {
        PreviewTokenService otherService = new PreviewTokenService(
            "another-secret",
            Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> service.parse(otherService.issue("patient-1", 42L)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("签名");
    }

    @Test
    void rejectsValidlySignedMalformedPayload() {
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
            "{\"patientId\":\"patient-1\",\"scheduleId\":\"not-a-number\"}".getBytes());
        PreviewTokenService signingService = new PreviewTokenService(
            "test-secret",
            Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneOffset.UTC)
        ) {
            @Override
            String sign(String value) {
                return super.sign(value);
            }
        };

        assertThatThrownBy(() -> signingService.parse(payload + "." + signingService.sign(payload)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsTokenForAnotherPatient() {
        String token = service.issue("patient-1", 42L);

        assertThatThrownBy(() -> service.parse(token, "patient-2"))
            .isInstanceOf(AccessDeniedException.class)
            .hasMessageContaining("患者");
    }

    @Test
    void acceptsTokenForBoundPatientAndSchedule() {
        String token = service.issue("patient-1", 42L);

        assertThat(service.parse(token, "patient-1"))
            .isEqualTo(new PreviewTokenPayload(
                "patient-1", 42L, Instant.parse("2026-11-24T10:10:00Z")));
    }
}
