package com.endev.tutoring.messaging;

import java.util.UUID;

// lessons.completed, written by booking-service when a tutor completes a lesson, read by
// catalog-service, which counts the lessons each tutor has taught for the public catalogue.
public record LessonCompleted(UUID lessonId, UUID tutorId) {
}
