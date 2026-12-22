package com.grocery.error;

import java.util.Map;

/** An error that should reach the client as a JSON body with the given HTTP status. */
public class ApiException extends RuntimeException {
    public final int status;
    public final Map<String, Object> details;

    public ApiException(int status, String message) {
        this(status, message, Map.of());
    }

    public ApiException(int status, String message, Map<String, Object> details) {
        super(message);
        this.status = status;
        this.details = details;
    }
}
