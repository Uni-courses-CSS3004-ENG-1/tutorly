package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// The role is right, but the lesson belongs to another tutor or student. 403.
public class NotYourLessonException extends ApiException {

    public NotYourLessonException() {
        super(HttpStatus.FORBIDDEN, "FORBIDDEN", "not your lesson");
    }
}
