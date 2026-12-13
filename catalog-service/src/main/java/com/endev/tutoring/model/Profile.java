package com.endev.tutoring.model;

import com.endev.tutoring.security.Caller;

// The signed-in person: who the token says they are, plus the name and email from their student or
// tutor row. tutor is null for a student.
public record Profile(Caller caller, String name, String email, Tutor tutor) {
}
