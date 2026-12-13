package com.endev.tutoring.exception;

import org.springframework.http.HttpStatus;

// The tutor already has a lesson within an hour of this start time. 409.
public class SlotTakenException extends ApiException {

    public SlotTakenException() {
        super(HttpStatus.CONFLICT, "SLOT_TAKEN", "the tutor already has a lesson at that time");
    }
}
