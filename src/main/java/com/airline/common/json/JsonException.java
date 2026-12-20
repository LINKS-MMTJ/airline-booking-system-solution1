package com.airline.common.json;

/** Thrown when JSON input is malformed or has an unexpected type. */
public class JsonException extends RuntimeException {
    public JsonException(String message) {
        super(message);
    }

    public JsonException(String message, Throwable cause) {
        super(message, cause);
    }
}
