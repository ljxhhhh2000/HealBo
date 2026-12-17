package com.healbo.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ApiErrorWriter errorWriter;

    public GlobalExceptionHandler(ApiErrorWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ApiError> handleNotFound(
            NoSuchElementException exception,
            HttpServletRequest request
    ) {
        String message = exception.getMessage();
        return errorWriter.response(
            request, HttpStatus.NOT_FOUND, "NOT_FOUND",
            message == null || message.isBlank() ? "Resource not found" : message, null);
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<ApiError> handleMissingRoute(Exception exception, HttpServletRequest request) {
        return errorWriter.response(request, HttpStatus.NOT_FOUND, errorWriter.safeMessage(HttpStatus.NOT_FOUND));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.METHOD_NOT_ALLOWED,
            errorWriter.safeMessage(HttpStatus.METHOD_NOT_ALLOWED));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleUnsupportedMediaType(
            HttpMediaTypeNotSupportedException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            errorWriter.safeMessage(HttpStatus.UNSUPPORTED_MEDIA_TYPE));
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<ApiError> handleNotAcceptable(
            HttpMediaTypeNotAcceptableException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.NOT_ACCEPTABLE,
            errorWriter.safeMessage(HttpStatus.NOT_ACCEPTABLE));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableMessage(
            HttpMessageNotReadableException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.BAD_REQUEST, "Request body is missing or invalid");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(
            MethodArgumentNotValidException exception,
            HttpServletRequest request
    ) {
        return validationError(exception.getBindingResult(), request);
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiError> handleBinding(BindException exception, HttpServletRequest request) {
        return validationError(exception.getBindingResult(), request);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiError> handleMethodValidation(
            HandlerMethodValidationException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request validation failed", null);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiError> handleMissingHeader(
            MissingRequestHeaderException exception,
            HttpServletRequest request
    ) {
        return validationError(
            Map.of(exception.getHeaderName(), "Header is required"), request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiError> handleConstraintViolation(
            ConstraintViolationException exception,
            HttpServletRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        exception.getConstraintViolations().forEach(violation ->
            fieldErrors.put(
                violation.getPropertyPath().toString(),
                validationMessage(violation.getMessage())));
        return validationError(fieldErrors, request);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> handleMissingParameter(
            MissingServletRequestParameterException exception,
            HttpServletRequest request
    ) {
        return validationError(
            Map.of(exception.getParameterName(), "Parameter is required"), request);
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiError> handleMissingPart(
            MissingServletRequestPartException exception,
            HttpServletRequest request
    ) {
        return validationError(Map.of(exception.getRequestPartName(), "Part is required"), request);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(
            MethodArgumentTypeMismatchException exception,
            HttpServletRequest request
    ) {
        return validationError(Map.of(exception.getName(), "Parameter has an invalid type"), request);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleUploadSize(
            MaxUploadSizeExceededException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.PAYLOAD_TOO_LARGE, "Upload is too large");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> handleResponseStatus(
            ResponseStatusException exception,
            HttpServletRequest request
    ) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String message = status.is5xxServerError()
            ? errorWriter.safeMessage(status)
            : exception.getReason();
        if (message == null || message.isBlank()) {
            message = errorWriter.safeMessage(status);
        }
        String code = exception instanceof ApiErrorCoded coded ? coded.errorCode()
            : status == HttpStatus.BAD_REQUEST ? "BAD_REQUEST"
            : status == HttpStatus.CONFLICT ? "CONFLICT"
            : status == HttpStatus.TOO_MANY_REQUESTS ? "RATE_LIMITED"
            : status == HttpStatus.PAYLOAD_TOO_LARGE ? "PAYLOAD_TOO_LARGE"
            : status.name();
        return errorWriter.response(request, status, code, message, null);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiError> handleAuthentication(
            AuthenticationException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required", null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(
            AccessDeniedException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied", null);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> concurrentChange(HttpServletRequest request) {
        return errorWriter.response(request, HttpStatus.CONFLICT, "账号已更新，请刷新后重试");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrityViolation(
            DataIntegrityViolationException exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.CONFLICT, "CONFLICT", "Request conflicts with existing data", null);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<ApiError> handleDataAccess(
            Exception exception,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
            "Service temporarily unavailable", null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        ApiError error = errorWriter.create(
            request, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
            errorWriter.safeMessage(HttpStatus.INTERNAL_SERVER_ERROR), null);
        logger.error("event=unhandled_request_error traceId={} exceptionType={}",
            safeLogField(error.traceId()), safeLogField(exception.getClass().getSimpleName()));
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .header(ApiErrorWriter.TRACE_HEADER, error.traceId())
            .body(error);
    }

    private static String safeLogField(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        String safe = value.replaceAll("[^A-Za-z0-9._:-]", "_");
        return safe.length() <= 128 ? safe : safe.substring(0, 128);
    }

    private ResponseEntity<ApiError> validationError(
            BindingResult bindingResult,
            HttpServletRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        bindingResult.getFieldErrors().forEach(error ->
            fieldErrors.put(error.getField(), validationMessage(error.getDefaultMessage())));
        bindingResult.getGlobalErrors().forEach(error ->
            fieldErrors.put("global", validationMessage(error.getDefaultMessage())));
        return validationError(fieldErrors, request);
    }

    private ResponseEntity<ApiError> validationError(
            Map<String, String> fieldErrors,
            HttpServletRequest request
    ) {
        return errorWriter.response(
            request, HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request validation failed", fieldErrors);
    }

    private String validationMessage(String message) {
        return message == null || message.isBlank() ? "Invalid value" : message;
    }
}
