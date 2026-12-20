package com.airline.common;

/** Wraps low-level SQL failures so callers do not need to handle SQLException directly. */
public class DataAccessException extends RuntimeException {
    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
