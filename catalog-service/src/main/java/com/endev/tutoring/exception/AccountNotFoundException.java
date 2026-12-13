package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// The token names a user that has no account row. 404.
public class AccountNotFoundException extends ApiException {

    public AccountNotFoundException(String username) {
        super(HttpStatus.NOT_FOUND, "NOT_FOUND", "account not found: " + username);
    }
}
