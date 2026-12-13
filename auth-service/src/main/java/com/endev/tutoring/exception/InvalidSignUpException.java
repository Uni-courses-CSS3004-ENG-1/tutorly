package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// A sign-up that the field annotations cannot catch alone, such as a tutor without a subject. 400.
public class InvalidSignUpException extends ApiException {

    public InvalidSignUpException(String message) {
        super(HttpStatus.BAD_REQUEST, "VALIDATION", message);
    }
}
