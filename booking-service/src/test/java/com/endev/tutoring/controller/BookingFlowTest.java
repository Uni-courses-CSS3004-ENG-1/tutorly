package com.endev.tutoring.controller;

import com.endev.tutoring.BookingServiceApplication;
import com.endev.tutoring.client.PaymentPort;
import com.endev.tutoring.messaging.KafkaProducer;
import com.endev.tutoring.messaging.LessonCompleted;
import com.endev.tutoring.messaging.ProfileCreatedListener;
import com.endev.tutoring.messaging.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static com.endev.tutoring.security.TestTokens.ALIYA;
import static com.endev.tutoring.security.TestTokens.DANA;
import static com.endev.tutoring.security.TestTokens.TIMUR;
import static com.endev.tutoring.security.TestTokens.otherTutor;
import static com.endev.tutoring.security.TestTokens.student;
import static com.endev.tutoring.security.TestTokens.tutor;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// A student books dana, dana confirms and completes, and nobody else may touch the lesson.
// booking-service alone: the tokens are jwt() stand-ins with the "pid" a real token carries, and the
// tutors and student arrive the way they do in production, as catalog.profiles events.
// The payment provider is a mock that accepts every hold; KafkaProducer is a mock too (no Kafka in tests).
@SpringBootTest(classes = BookingServiceApplication.class)
@AutoConfigureMockMvc
class BookingFlowTest {

    // tomorrow at a whole hour, so it is always @Future
    private static final OffsetDateTime TOMORROW = OffsetDateTime.now(ZoneOffset.UTC)
            .plusDays(1).truncatedTo(ChronoUnit.HOURS);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private ProfileCreatedListener profiles;

    @MockitoBean
    private PaymentPort payments;

    @MockitoBean
    private KafkaProducer kafkaProducer;

    @AfterEach
    void removeTestRows() {
        jdbc.update("DELETE FROM lesson");
    }

    @BeforeEach
    void cleanRowsAndCopyProfiles() throws Exception {
        removeTestRows();
        profiles.on("""
                {"id":"%s","role":"STUDENT","name":"Aliya Nurlanova"}""".formatted(ALIYA));
        profiles.on("""
                {"id":"%s","role":"TUTOR","name":"Dana Smith","hourlyRate":25.00}""".formatted(DANA));
        profiles.on("""
                {"id":"%s","role":"TUTOR","name":"Timur Akhmetov","hourlyRate":30.00}""".formatted(TIMUR));
    }

    private ResultActions book(RequestPostProcessor who, UUID tutorId, OffsetDateTime startsAt) throws Exception {
        return mvc.perform(post("/api/v1/lessons/book").with(who)
                .contentType(APPLICATION_JSON)
                .content("{\"tutorId\":\"%s\",\"subject\":\"Algebra\",\"startsAt\":\"%s\"}"
                        .formatted(tutorId, startsAt)));
    }

    private UUID booked() throws Exception {
        String body = book(student(), DANA, TOMORROW).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asText());
    }

    private ResultActions move(RequestPostProcessor who, UUID id, String verb) throws Exception {
        return mvc.perform(post("/api/v1/lessons/{id}/" + verb, id).with(who));
    }

    private String storedStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM lesson WHERE id = ?", String.class, id);
    }

    @Test
    void aStudentBooksAndTheLessonCarriesBothNames() throws Exception {
        book(student(), DANA, TOMORROW)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("REQUESTED")))
                .andExpect(jsonPath("$.businessKey", startsWith("LES-")))
                .andExpect(jsonPath("$.studentId", is(ALIYA.toString())))
                .andExpect(jsonPath("$.tutorName", is("Dana Smith")))
                .andExpect(jsonPath("$.studentName", is("Aliya Nurlanova")))
                .andExpect(jsonPath("$.hourlyRate", is(25.0)));
    }

    @Test
    void eachSideSeesItsOwnLessons() throws Exception {
        booked();

        mvc.perform(get("/api/v1/lessons/mine").with(student()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/v1/lessons/mine").with(tutor()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].studentName", is("Aliya Nurlanova")));
        mvc.perform(get("/api/v1/lessons/mine").with(otherTutor()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/lessons/mine")).andExpect(status().isUnauthorized());
    }

    @Test
    void aTutorCannotBook() throws Exception {
        book(tutor(), DANA, TOMORROW)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));
    }

    @Test
    void aClashingTimeIs409AndAPastTimeIs400() throws Exception {
        booked();

        book(student(), DANA, TOMORROW.plusMinutes(30))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("SLOT_TAKEN")));
        book(student(), DANA, TOMORROW.plusHours(1)).andExpect(status().isCreated());
        book(student(), DANA, OffsetDateTime.now().minusDays(1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("startsAt must be a future date")));
        // a tutor booking-service has never heard of
        book(student(), UUID.randomUUID(), TOMORROW.plusDays(1)).andExpect(status().isNotFound());
    }

    @Test
    void theTutorConfirmsThenCompletesAndTheCatalogueIsTold() throws Exception {
        UUID lesson = booked();

        move(tutor(), lesson, "confirm").andExpect(status().isOk()).andExpect(jsonPath("$.status", is("CONFIRMED")));
        move(tutor(), lesson, "complete").andExpect(status().isOk()).andExpect(jsonPath("$.status", is("COMPLETED")));
        assertEquals("COMPLETED", storedStatus(lesson));

        // one lessons.completed event is sent, for catalog-service to count
        verify(kafkaProducer).sendEvent(Topics.LESSONS_COMPLETED, lesson, new LessonCompleted(lesson, DANA));
    }

    @Test
    void anotherTutorMayNotTouchDanasLesson() throws Exception {
        UUID lesson = booked();

        move(otherTutor(), lesson, "confirm")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message", is("not your lesson")));
        move(otherTutor(), lesson, "cancel").andExpect(status().isForbidden());
        assertEquals("REQUESTED", storedStatus(lesson));
    }

    @Test
    void aStudentMayNotCompleteButMayCancelTheirBooking() throws Exception {
        UUID lesson = booked();

        move(student(), lesson, "complete")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message", is("not allowed for your role")));
        move(student(), lesson, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status", is("CANCELLED")));
        move(tutor(), lesson, "confirm")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("INVALID_TRANSITION")));
        assertEquals("CANCELLED", storedStatus(lesson));
    }

    @Test
    void aRequestedLessonCannotBeCompletedAndTellsNobody() throws Exception {
        UUID lesson = booked();

        move(tutor(), lesson, "complete").andExpect(status().isConflict());
        assertEquals("REQUESTED", storedStatus(lesson));
        verifyNoInteractions(kafkaProducer);
    }
}
