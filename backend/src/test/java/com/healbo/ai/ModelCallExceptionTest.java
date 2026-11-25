package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.exception.TimeoutException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class ModelCallExceptionTest {
    @ParameterizedTest
    @MethodSource("transientCauses")
    void classifiesTransientProviderAndTransportCausesAsRetryable(Throwable cause) {
        ModelCallException exception = new ModelCallException(
            "model call failed", new IllegalStateException("provider wrapper", cause));

        assertThat(exception.isRetryable()).isTrue();
    }

    private static Stream<Throwable> transientCauses() {
        return Stream.of(
            new TimeoutException("timeout"),
            new RateLimitException("rate limited"),
            new InternalServerException("server error"),
            new RetriableException("temporarily unavailable"),
            new HttpException(429, "rate limited"),
            new HttpException(503, "unavailable"),
            new java.util.concurrent.TimeoutException(),
            new SocketTimeoutException("read timed out"),
            new ConnectException("connection refused"),
            new SocketException("connection reset"),
            new IOException("transport failed")
        );
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 422})
    void doesNotRetryProviderClientErrors(int statusCode) {
        assertThat(new ModelCallException("provider rejected request", new HttpException(statusCode, "error"))
            .isRetryable()).isFalse();
    }

    @Test
    void doesNotRetryParsingToolMemoryOrValidationFailures() {
        assertThat(new ModelCallException("parse failed", new NumberFormatException("invalid version"))
            .isRetryable()).isFalse();
        assertThat(new ModelCallException("tool failed", new IllegalStateException("tool error"))
            .isRetryable()).isFalse();
        assertThat(new ModelCallException("memory failed", new IllegalStateException("memory error"))
            .isRetryable()).isFalse();
        assertThat(new ModelCallException("validation failed", new InvalidRequestException("invalid output"))
            .isRetryable()).isFalse();
    }

    @Test
    void explicitNonRetriableCauseOverridesNestedTransportCause() {
        ModelCallException exception = new ModelCallException(
            "invalid request", new NonRetriableException("non-retriable", new SocketTimeoutException("timeout")));

        assertThat(exception.isRetryable()).isFalse();
    }

    @Test
    void missingCauseOrFailureMessageDoesNotImplyRetryability() {
        assertThat(new ModelCallException("provider timeout").isRetryable()).isFalse();
        assertThat(new ModelCallException("provider unavailable", null).isRetryable()).isFalse();
    }
}
