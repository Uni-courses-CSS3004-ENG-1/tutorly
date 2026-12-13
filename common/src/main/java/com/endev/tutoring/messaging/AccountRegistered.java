package com.endev.tutoring.messaging;

import java.math.BigDecimal;
import java.util.UUID;

// accounts.registered, written by auth-service when someone signs up, read by catalog-service.
// profileId is chosen by auth-service and becomes the tutor or student id in catalog-service, so the
// token (claim "pid") and the profile agree from the start. subject, hourlyRate and bio: tutors only.
// No password and no hash: those never leave auth-service.
public record AccountRegistered(UUID profileId, String role, String name, String email,
                                String subject, BigDecimal hourlyRate, String bio) {
}
