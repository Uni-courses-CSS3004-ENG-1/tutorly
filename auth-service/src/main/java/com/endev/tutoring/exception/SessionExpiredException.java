package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// POST /api/v1/auth/refresh without a valid refresh cookie. 401: the person logs in again.
public class SessionExpiredException extends ApiException {

    public SessionExpiredException() {
        super(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "session expired, log in again");
    }
}
