package com.healbo.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

    @ParameterizedTest
    @ValueSource(strings = {".", "..."})
    void rejectsTrailingTokenSeparators(String separator) {
        String token = service.issue("patient-1", 42L);

        assertThatThrownBy(() -> service.parse(token + separator))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsPaddedPayloadEvenWithMatchingSignature() {
        String canonicalPayload = encode(
            "{\"patientId\":\"patient-1\",\"scheduleId\":42,\"expiresAtEpochSecond\":1795515000} ");
        String paddedPayload = withPadding(canonicalPayload);

        assertThatThrownBy(() -> service.parse(paddedPayload + "." + service.sign(paddedPayload)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsPaddedSignatureEvenWithMatchingHmacBytes() {
        String token = service.issue("patient-1", 42L);
        String[] parts = token.split("\\.");
        String paddedSignature = withPadding(parts[1]);

        assertThatThrownBy(() -> service.parse(parts[0] + "." + paddedSignature))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("签名");
    }

    @Test
    void rejectsNonCanonicalPayloadEvenWithMatchingSignature() {
        String payloadJson = "{\"patientId\":\"patient-1\",\"scheduleId\":42,"
            + "\"expiresAtEpochSecond\":1795515000}";
        String canonicalPayload = encode(payloadJson);
        while (canonicalPayload.length() % 4 == 0 || canonicalPayload.length() % 4 == 1) {
            payloadJson += " ";
            canonicalPayload = encode(payloadJson);
        }
        String nonCanonicalPayload = withNonZeroUnusedBits(canonicalPayload);

        assertThatThrownBy(() -> service.parse(
            nonCanonicalPayload + "." + service.sign(nonCanonicalPayload)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsNonCanonicalSignatureWithMatchingHmacBytes() {
        String token = service.issue("patient-1", 42L);
        String[] parts = token.split("\\.");
        String nonCanonicalSignature = withNonZeroUnusedBits(parts[1]);

        assertThatThrownBy(() -> service.parse(parts[0] + "." + nonCanonicalSignature))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("签名");
    }

    @Test
    void rejectsValidlySignedNumericStringScheduleId() {
        String token = signedPayload("{\"patientId\":\"patient-1\",\"scheduleId\":\"42\","
            + "\"expiresAtEpochSecond\":1795515000}");

        assertThatThrownBy(() -> service.parse(token))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsCorrectlySignedFractionalScheduleId() {
        String token = signedPayload("{\"patientId\":\"patient-1\",\"scheduleId\":42.9,"
            + "\"expiresAtEpochSecond\":1795515000}");

        assertThatThrownBy(() -> service.parse(token))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @ParameterizedTest
    @ValueSource(strings = {"9223372036854775808", "-9223372036854775809"})
    void rejectsCorrectlySignedScheduleIdOutsideLongRange(String scheduleId) {
        String token = signedPayload("{\"patientId\":\"patient-1\",\"scheduleId\":" + scheduleId
            + ",\"expiresAtEpochSecond\":1795515000}");

        assertThatThrownBy(() -> service.parse(token))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("格式");
    }

    @Test
    void rejectsCorrectlySignedFractionalExpiry() {
        String token = signedPayload("{\"patientId\":\"patient-1\",\"scheduleId\":42,"
            + "\"expiresAtEpochSecond\":1795515001.9}");

        assertThatThrownBy(() -> service.parse(token))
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

    private String signedPayload(String payloadJson) {
        String payload = encode(payloadJson);
        return payload + "." + service.sign(payload);
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String withPadding(String value) {
        return value + "=".repeat((4 - value.length() % 4) % 4);
    }

    private static String withNonZeroUnusedBits(String value) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        int lastIndex = value.length() - 1;
        char lastCharacter = value.charAt(lastIndex);
        int nextCharacter = alphabet.indexOf(lastCharacter) + 1;
        return value.substring(0, lastIndex) + alphabet.charAt(nextCharacter);
    }
}
