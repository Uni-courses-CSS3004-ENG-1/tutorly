package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// A second lesson with a business key that is already taken.
// Unchecked, so a transaction that lets it escape is rolled back.
public class DuplicateLessonException extends ApiException {

    public DuplicateLessonException(String businessKey) {
        super(HttpStatus.CONFLICT, "DUPLICATE", "duplicate lesson: " + businessKey);
    }
}
