package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// The parent of every "this request cannot be done" error in the three services. Each one says its own
// HTTP status and code, so the one GlobalExceptionHandler in common can answer for all of them.
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    protected ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
