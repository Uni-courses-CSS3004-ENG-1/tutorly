package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

import java.util.UUID;

// No student row has this UUID. The status: 404.
public class StudentNotFoundException extends ApiException {

    public StudentNotFoundException(UUID id) {
        super(HttpStatus.NOT_FOUND, "NOT_FOUND", "student not found: " + id);
    }
}
