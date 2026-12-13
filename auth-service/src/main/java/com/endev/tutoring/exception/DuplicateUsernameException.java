package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// Somebody already has this username. The status: 409.
public class DuplicateUsernameException extends ApiException {

    public DuplicateUsernameException(String username) {
        super(HttpStatus.CONFLICT, "DUPLICATE", "username already taken: " + username);
    }
}
