package com.airline.coordinator;

import com.airline.common.json.JsonObject;

/** Failure while calling an airline server over HTTP (unavailable or an error response). */
public class AirlineCallException extends RuntimeException {
    private final String code;
    private final int httpStatus;
    private final boolean unavailable;
    private final JsonObject details;

    public AirlineCallException(String code, String message, int httpStatus, boolean unavailable, JsonObject details) {
        super(message);
        this.code = code;
        this.httpStatus = httpStatus;
        this.unavailable = unavailable;
        this.details = details;
    }

    public static AirlineCallException unavailable(String airlineCode, Throwable cause) {
        return new AirlineCallException("AIRLINE_UNAVAILABLE",
                "航空公司 " + airlineCode + " 服务暂时不可用", 503, true, null);
    }

    public static AirlineCallException protocolError(String airlineCode, String message) {
        return new AirlineCallException("AIRLINE_BAD_RESPONSE",
                "航空公司 " + airlineCode + " 返回了无法解析的响应: " + message, 502, false, null);
    }

    public String code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public boolean unavailable() {
        return unavailable;
    }

    public JsonObject details() {
        return details;
    }
}
