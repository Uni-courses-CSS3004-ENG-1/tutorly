package com.endev.tutoring.messaging;

import com.endev.tutoring.CatalogServiceApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static com.endev.tutoring.security.TestTokens.ALIYA;
import static com.endev.tutoring.security.TestTokens.DANA;
import static com.endev.tutoring.security.TestTokens.student;
import static com.endev.tutoring.security.TestTokens.tutor;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// What catalog-service does with the events of the other two services. The listeners are called with
// the JSON exactly as Kafka would hand it over, and KafkaProducer is a mock, so a test sees what would
// be sent. Kafka itself is tested by e2e/smoke.sh.
@SpringBootTest(classes = CatalogServiceApplication.class)
@AutoConfigureMockMvc
class CatalogEventsTest {

    private static final String DANA_SIGNED_UP = """
            {"profileId":"%s","role":"TUTOR","name":"Dana Smith","email":"dana@events.test",
             "subject":"Algebra","hourlyRate":25.00,"bio":"Maths teacher for eight years."}""".formatted(DANA);
    private static final String ALIYA_SIGNED_UP = """
            {"profileId":"%s","role":"STUDENT","name":"Aliya Nurlanova","email":"aliya@events.test"}"""
            .formatted(ALIYA);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private KafkaProducer kafkaProducer;

    @Autowired
    private AccountRegisteredListener signUps;

    @Autowired
    private LessonCompletedListener completed;

    @AfterEach
    @BeforeEach
    void cleanRows() {
        jdbc.update("DELETE FROM taught_lesson");
        jdbc.update("DELETE FROM student");
        jdbc.update("DELETE FROM tutor");
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    @Test
    void aSignUpEventMakesTheProfileWithTheTokensId() throws Exception {
        signUps.on(DANA_SIGNED_UP);
        signUps.on(ALIYA_SIGNED_UP);

        // GET /api/v1/account finds each by the token's pid
        mvc.perform(get("/api/v1/account").with(tutor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username", is("dana")))
                .andExpect(jsonPath("$.role", is("TUTOR")))
                .andExpect(jsonPath("$.name", is("Dana Smith")))
                .andExpect(jsonPath("$.tutorId", is(DANA.toString())))
                .andExpect(jsonPath("$.subject", is("Algebra")))
                .andExpect(jsonPath("$.hourlyRate", is(25.0)))
                .andExpect(jsonPath("$.bio", is("Maths teacher for eight years.")));
        mvc.perform(get("/api/v1/account").with(student()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentId", is(ALIYA.toString())))
                .andExpect(jsonPath("$.subject").doesNotExist());
    }

    // each new profile is announced on catalog.profiles, so booking-service can copy it
    @Test
    void aNewProfileSendsOneEventForBooking() throws Exception {
        signUps.on(DANA_SIGNED_UP);

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(kafkaProducer).sendEvent(eq(Topics.PROFILES), eq(DANA), sent.capture());
        ProfileCreated event = (ProfileCreated) sent.getValue();
        assertAll(
                () -> assertEquals(DANA, event.id()),
                () -> assertEquals("TUTOR", event.role()),
                () -> assertEquals("Dana Smith", event.name()),
                () -> assertEquals(0, new BigDecimal("25.00").compareTo(event.hourlyRate())));
    }

    // Kafka delivers at least once: the same sign-up twice is still one profile and one event
    @Test
    void theSameSignUpTwiceIsOneProfile() throws Exception {
        signUps.on(DANA_SIGNED_UP);
        signUps.on(DANA_SIGNED_UP);

        assertEquals(1, count("SELECT count(*) FROM tutor"));
        verify(kafkaProducer, times(1)).sendEvent(eq(Topics.PROFILES), any(), any());
    }

    // right after sign-up the event may still be on its way: no profile yet is a 404, and the page retries
    @Test
    void beforeTheEventArrivesTheProfileIs404() throws Exception {
        mvc.perform(get("/api/v1/account").with(student()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("NOT_FOUND")));
        mvc.perform(get("/api/v1/account")).andExpect(status().isUnauthorized());
    }

    // lessons.completed -> the public catalogue counts the lesson, once however often it arrives
    @Test
    void aCompletedLessonIsCountedOnce() throws Exception {
        signUps.on(DANA_SIGNED_UP);
        UUID lesson = UUID.randomUUID();
        String event = """
                {"lessonId":"%s","tutorId":"%s"}""".formatted(lesson, DANA);

        completed.on(event);
        completed.on(event);

        mvc.perform(get("/api/v1/tutors"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')].lessonsTaught".formatted(DANA), contains(1)));
    }
}
