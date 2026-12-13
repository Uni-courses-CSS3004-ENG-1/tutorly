package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

import java.util.UUID;

// No lesson row has this UUID. 404.
public class LessonNotFoundException extends ApiException {

    public LessonNotFoundException(UUID id) {
        super(HttpStatus.NOT_FOUND, "NOT_FOUND", "lesson not found: " + id);
    }
}
