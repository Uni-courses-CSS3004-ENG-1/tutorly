package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

import java.util.UUID;

// No tutor row has this UUID. The status: 404.
public class TutorNotFoundException extends ApiException {

    public TutorNotFoundException(UUID id) {
        super(HttpStatus.NOT_FOUND, "NOT_FOUND", "tutor not found: " + id);
    }
}
