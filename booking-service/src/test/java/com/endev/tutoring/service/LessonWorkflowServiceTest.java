package com.endev.tutoring.service;

import com.endev.tutoring.security.Caller;
import com.endev.tutoring.security.TestTokens;
import com.endev.tutoring.BookingServiceApplication;
import com.endev.tutoring.client.PaymentPort;
import com.endev.tutoring.exception.LessonNotFoundException;
import com.endev.tutoring.exception.LessonTransitionException;
import com.endev.tutoring.model.Lesson;
import com.endev.tutoring.model.LessonId;
import com.endev.tutoring.model.LessonStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// The second lock, without HTTP: @PreAuthorize on the service method, against PostgreSQL.
// The payment provider is a mock that accepts every hold.
@SpringBootTest(classes = BookingServiceApplication.class)
class LessonWorkflowServiceTest {

    // the callers, as the controller reads them from a token
    private static final Caller ALIYA = new Caller("aliya", "STUDENT", TestTokens.ALIYA);
    private static final Caller DANA = new Caller("dana", "TUTOR", TestTokens.DANA);

    @Autowired
    private LessonWorkflowService workflow;

    @Autowired
    private LessonRegistrationService registration;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private PaymentPort payments;

    private UUID requested;

    @BeforeEach
    void oneRequestedLesson() {
        jdbc.update("DELETE FROM lesson");
        requested = registration.create(new LessonId("LES-2026-0700"), "Algebra").id();
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM lesson WHERE id = ?", String.class, id);
    }

    @Nested
    @DisplayName("who may confirm")
    class Who {

        @Test
        @WithMockUser(username = "aliya", roles = "STUDENT")
        void aStudentIsDeniedAndTheRowStays() {
            assertThrows(AccessDeniedException.class, () -> workflow.confirm(requested, ALIYA));
            assertEquals("REQUESTED", status(requested));
            verifyNoInteractions(payments);
        }

        @Test
        void nobodyLoggedInIsDenied() {
            assertThrows(AuthenticationCredentialsNotFoundException.class,
                    () -> workflow.confirm(requested, DANA));
            assertEquals("REQUESTED", status(requested));
        }

        @Test
        @WithMockUser(username = "dana", roles = "TUTOR")
        void aTutorConfirms() {
            Lesson confirmed = workflow.confirm(requested, DANA);
            assertAll(
                    () -> assertEquals(LessonStatus.CONFIRMED, confirmed.status()),
                    () -> assertEquals("CONFIRMED", status(requested)));
        }
    }

    @Nested
    @DisplayName("what the rules allow")
    @WithMockUser(username = "dana", roles = "TUTOR")
    class Rules {

        // a retry returns the lesson as it is and never holds the payment a second time
        @Test
        void confirmingTwiceReturnsTheLessonAndHoldsOnce() {
            Lesson first = workflow.confirm(requested, DANA);
            Lesson again = workflow.confirm(requested, DANA);

            assertAll(
                    () -> assertEquals(LessonStatus.CONFIRMED, again.status()),
                    () -> assertEquals(first.businessKey(), again.businessKey()),
                    () -> assertEquals("CONFIRMED", status(requested)));
            verify(payments, times(1)).hold(new LessonId("LES-2026-0700"));
        }

        @Test
        void aCancelledLessonCannotBeConfirmed() {
            jdbc.update("UPDATE lesson SET status = 'CANCELLED' WHERE id = ?", requested);

            assertThrows(LessonTransitionException.class, () -> workflow.confirm(requested, DANA));
            assertEquals("CANCELLED", status(requested));
        }

        @Test
        void anUnknownLessonIsNotFound() {
            assertThrows(LessonNotFoundException.class, () -> workflow.confirm(UUID.randomUUID(), DANA));
        }
    }
}
