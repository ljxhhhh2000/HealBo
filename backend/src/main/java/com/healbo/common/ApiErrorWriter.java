package com.healbo.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

@Component
public class ApiErrorWriter implements AuthenticationEntryPoint, AccessDeniedHandler {
    public static final String TRACE_HEADER = "X-Trace-Id";

    private final ObjectMapper objectMapper;

    public ApiErrorWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ApiError create(HttpServletRequest request, HttpStatus status, String message) {
        return create(request, status, codeFor(status), message, null);
    }

    public ApiError create(
            HttpServletRequest request,
            HttpStatus status,
            String code,
            String message,
            Map<String, String> fieldErrors
    ) {
        String traceId = request.getHeader(TRACE_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = request.getAttribute(TRACE_HEADER) instanceof String existing
                ? existing : UUID.randomUUID().toString();
            request.setAttribute(TRACE_HEADER, traceId);
        }
        return new ApiError(code, message, traceId, java.time.Instant.now(), fieldErrors);
    }

    public ResponseEntity<ApiError> response(
            HttpServletRequest request, HttpStatus status, String message
    ) {
        ApiError error = create(request, status, message);
        return ResponseEntity.status(status)
            .header(TRACE_HEADER, error.traceId())
            .body(error);
    }

    public ResponseEntity<ApiError> response(
            HttpServletRequest request,
            HttpStatus status,
            String code,
            String message,
            Map<String, String> fieldErrors
    ) {
        ApiError error = create(request, status, code, message, fieldErrors);
        return ResponseEntity.status(status)
            .header(TRACE_HEADER, error.traceId())
            .body(error);
    }

    public void write(HttpServletResponse response, ApiError error) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader(TRACE_HEADER, error.traceId());
        objectMapper.writeValue(response.getOutputStream(), error);
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        write(response, create(
            request,
            HttpStatus.UNAUTHORIZED,
            "UNAUTHORIZED",
            "Authentication required",
            null
        ));
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            org.springframework.security.access.AccessDeniedException deniedException
    ) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        write(response, create(
            request,
            HttpStatus.FORBIDDEN,
            "FORBIDDEN",
            "Access denied",
            null
        ));
    }

    private String codeFor(HttpStatus status) {
        return switch (status) {
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case TOO_MANY_REQUESTS -> "RATE_LIMITED";
            case METHOD_NOT_ALLOWED -> "METHOD_NOT_ALLOWED";
            case NOT_ACCEPTABLE -> "NOT_ACCEPTABLE";
            case UNSUPPORTED_MEDIA_TYPE -> "UNSUPPORTED_MEDIA_TYPE";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : "ERROR";
        };
    }

    public String safeMessage(HttpStatus status) {
        if (status.is5xxServerError()) {
            return "An unexpected error occurred";
        }
        return switch (status) {
            case UNAUTHORIZED -> "Authentication required";
            case FORBIDDEN -> "Access denied";
            case TOO_MANY_REQUESTS -> "Rate limit exceeded";
            case NOT_FOUND -> "Resource not found";
            case METHOD_NOT_ALLOWED -> "HTTP method is not supported for this endpoint";
            case NOT_ACCEPTABLE -> "Requested response type is not supported";
            case UNSUPPORTED_MEDIA_TYPE -> "Request media type is not supported";
            default -> status.getReasonPhrase();
        };
    }
}
