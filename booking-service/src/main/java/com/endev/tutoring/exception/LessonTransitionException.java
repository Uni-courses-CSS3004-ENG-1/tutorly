package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// The lesson rules refused the move, for example confirming a lesson that is already COMPLETED.
// Unchecked, so the transaction rolls back and the row keeps its status.
public class LessonTransitionException extends ApiException {

    public LessonTransitionException(String message) {
        super(HttpStatus.CONFLICT, "INVALID_TRANSITION", message);
    }
}
