package com.healbo.booking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
public class PreviewTokenService {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final byte[] secret;
    private final long ttlSeconds;
    private final Clock clock;

    public PreviewTokenService(String secret, Clock clock) {
        this(secret, 600, clock);
    }

    @Autowired
    public PreviewTokenService(
            @Value("${healbo.booking.preview-secret}") String secret,
            @Value("${healbo.booking.preview-ttl-seconds}") long ttlSeconds,
            Clock clock
    ) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("preview secret must not be blank");
        }
        if (ttlSeconds <= 0) {
            throw new IllegalArgumentException("preview TTL must be positive");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public String issue(String patientId, Long scheduleId) {
        validateBinding(patientId, scheduleId);
        Instant expiresAt = clock.instant().plusSeconds(ttlSeconds);
        String payload = MAPPER.createObjectNode()
            .put("patientId", patientId)
            .put("scheduleId", scheduleId)
            .put("expiresAtEpochSecond", expiresAt.getEpochSecond())
            .toString();
        String encoded = URL_ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return encoded + "." + sign(encoded);
    }

    public PreviewTokenPayload parse(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("预览令牌格式无效");
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException("预览令牌格式无效");
        }

        byte[] suppliedSignature;
        try {
            suppliedSignature = decodeCanonicalUrlBase64(parts[1]);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("预览令牌签名无效", exception);
        }
        byte[] expectedSignature = signatureBytes(parts[0]);
        if (suppliedSignature.length != expectedSignature.length
            || !MessageDigest.isEqual(expectedSignature, suppliedSignature)) {
            throw new IllegalArgumentException("预览令牌签名无效");
        }

        JsonNode json;
        try {
            String payloadJson = new String(
                decodeCanonicalUrlBase64(parts[0]), StandardCharsets.UTF_8);
            json = MAPPER.readTree(payloadJson);
        } catch (IllegalArgumentException | JsonProcessingException exception) {
            throw new IllegalArgumentException("预览令牌格式无效", exception);
        }
        if (json == null || !json.isObject()) {
            throw new IllegalArgumentException("预览令牌格式无效");
        }

        try {
            String patientId = requiredText(json, "patientId");
            Long scheduleId = requiredPositiveLong(json, "scheduleId");
            long expiresAtEpochSecond = requiredPositiveLong(json, "expiresAtEpochSecond");
            validateBinding(patientId, scheduleId);
            PreviewTokenPayload payload = new PreviewTokenPayload(
                patientId, scheduleId, Instant.ofEpochSecond(expiresAtEpochSecond));
            if (!clock.instant().isBefore(payload.expiresAt())) {
                throw new IllegalArgumentException("预览令牌已过期");
            }
            return payload;
        } catch (IllegalArgumentException exception) {
            if (exception.getMessage() != null && exception.getMessage().contains("过期")) {
                throw exception;
            }
            throw new IllegalArgumentException("预览令牌格式无效", exception);
        }
    }

    public PreviewTokenPayload parse(String token, String expectedPatientId) {
        PreviewTokenPayload payload = parse(token);
        if (!payload.patientId().equals(expectedPatientId)) {
            throw new AccessDeniedException("预览令牌不属于当前患者");
        }
        return payload;
    }

    String sign(String value) {
        return URL_ENCODER.encodeToString(signatureBytes(value));
    }

    private byte[] signatureBytes(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to sign preview token", exception);
        }
    }

    private static byte[] decodeCanonicalUrlBase64(String value) {
        byte[] decoded = URL_DECODER.decode(value);
        if (!URL_ENCODER.encodeToString(decoded).equals(value)) {
            throw new IllegalArgumentException("Base64 value is not canonical and unpadded");
        }
        return decoded;
    }

    private static String requiredText(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.asText();
    }

    private static long requiredPositiveLong(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
            || value.asLong() <= 0) {
            throw new IllegalArgumentException(field + " must be a positive integer");
        }
        return value.asLong();
    }

    private static void validateBinding(String patientId, Long scheduleId) {
        if (patientId == null || patientId.isBlank()) {
            throw new IllegalArgumentException("patientId must not be blank");
        }
        if (scheduleId == null || scheduleId <= 0) {
            throw new IllegalArgumentException("scheduleId must be positive");
        }
    }
}
