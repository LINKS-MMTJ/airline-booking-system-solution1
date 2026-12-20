package com.airline.common;

import com.airline.common.json.JsonObject;

/** An error that can be translated directly into an HTTP JSON error response. */
public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    private final JsonObject details;

    public ApiException(int status, String code, String message) {
        this(status, code, message, null, null);
    }

    public ApiException(int status, String code, String message, JsonObject details) {
        this(status, code, message, details, null);
    }

    public ApiException(int status, String code, String message, JsonObject details, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public JsonObject details() {
        return details;
    }
}
