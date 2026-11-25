package com.healbo.ai;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.service.output.OutputParsingException;
import java.io.IOException;
import java.net.ConnectException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public class ModelCallException extends IllegalStateException {
    private static final Set<String> NON_TRANSIENT_FAILURE_CLASSES = Set.of(
        "ToolExecutionException", "ToolInvocationException", "ToolExecutionError",
        "MemoryException", "ChatMemoryException", "ValidationException"
    );

    private final boolean retryable;

    public ModelCallException(String message) {
        super(message);
        this.retryable = false;
    }

    public ModelCallException(String message, Throwable cause) {
        super(message, cause);
        this.retryable = isTransientCause(cause);
    }

    public boolean isRetryable() {
        return retryable;
    }

    private static boolean isTransientCause(Throwable cause) {
        boolean transientCauseFound = false;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = cause;
        while (current != null && visited.add(current)) {
            if (isExplicitNonTransientFailure(current)) {
                return false;
            }
            if (current instanceof RetriableException
                    || current instanceof TimeoutException
                    || current instanceof java.util.concurrent.TimeoutException
                    || current instanceof ConnectException
                    || current instanceof IOException) {
                transientCauseFound = true;
            }
            if (current instanceof HttpException httpException) {
                int statusCode = httpException.statusCode();
                if (statusCode == 429 || (statusCode >= 500 && statusCode <= 599)) {
                    transientCauseFound = true;
                }
            }
            current = current.getCause();
        }
        return transientCauseFound;
    }

    private static boolean isExplicitNonTransientFailure(Throwable failure) {
        return failure instanceof NonRetriableException
            || failure instanceof OutputParsingException
            || failure instanceof IllegalArgumentException
            || NON_TRANSIENT_FAILURE_CLASSES.contains(failure.getClass().getSimpleName());
    }
}
