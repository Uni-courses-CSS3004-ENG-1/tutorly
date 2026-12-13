package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// A tutor or student with this email already exists. The status: 409.
public class DuplicateEmailException extends ApiException {

    public DuplicateEmailException(String email) {
        super(HttpStatus.CONFLICT, "DUPLICATE", "email already exists: " + email);
    }
}
