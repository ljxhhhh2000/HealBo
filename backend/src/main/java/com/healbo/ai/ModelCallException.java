package com.healbo.ai;

public class ModelCallException extends IllegalStateException {
    public ModelCallException(String message) {
        super(message);
    }

    public ModelCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
