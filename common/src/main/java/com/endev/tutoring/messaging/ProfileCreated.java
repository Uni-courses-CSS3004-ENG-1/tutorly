package com.endev.tutoring.messaging;

import java.math.BigDecimal;
import java.util.UUID;

// catalog.profiles, written by catalog-service when a tutor or student is created, read by
// booking-service, which keeps the few fields a lesson card needs. hourlyRate is null for a student.
public record ProfileCreated(UUID id, String role, String name, BigDecimal hourlyRate) {
}
