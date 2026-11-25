package com.healbo.ai;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.RetriableException;
import dev.langchain4j.exception.TimeoutException;
import java.io.IOException;
import java.net.ConnectException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public class ModelCallException extends IllegalStateException {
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
            if (current instanceof NonRetriableException) {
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
}
