package com.healbo.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
        new ApiErrorWriter(new ObjectMapper())
    );

    @Test
    void unexpectedFailureLogDoesNotLeakPromptResponseCredentialsOrIdentifier(CapturedOutput output) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Trace-Id", "unhandled-trace-123");

        ResponseEntity<ApiError> response = handler.handleUnexpected(
                new IllegalStateException("raw prompt raw response apiKey=offline-secret phone=13800138000"),
                request
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().traceId()).isEqualTo("unhandled-trace-123");
        assertThat(output).contains("traceId=unhandled-trace-123", "exceptionType=IllegalStateException")
            .doesNotContain("raw prompt", "raw response", "offline-secret", "13800138000");
    }

    @Test
    void returnsRateLimitedCodeForTooManyRequests() {
        ResponseEntity<ApiError> response = handler.handleResponseStatus(
                new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded"),
                new MockHttpServletRequest()
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("RATE_LIMITED");
    }

    @Test
    void returnsStableNotFoundContract() {
        ResponseEntity<ApiError> response = handler.handleNotFound(
                new NoSuchElementException("missing"),
                new MockHttpServletRequest()
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("NOT_FOUND");
        assertThat(response.getBody().message()).isEqualTo("missing");
        assertThat(response.getBody().traceId()).isNotBlank();
    }
}
