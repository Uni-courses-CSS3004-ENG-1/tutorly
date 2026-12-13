package com.endev.tutoring.controller;

import com.endev.tutoring.BookingServiceApplication;
import com.endev.tutoring.messaging.ProfileCreatedListener;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static com.endev.tutoring.security.TestTokens.ALIYA;
import static com.endev.tutoring.security.TestTokens.DANA;
import static com.endev.tutoring.security.TestTokens.student;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// POST /api/v1/lessons with a tutor and a student: both must be in booking's copy of the profiles.
@SpringBootTest(classes = BookingServiceApplication.class)
@AutoConfigureMockMvc
class LessonLinksTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private ProfileCreatedListener profiles;

    @AfterEach
    void removeLessons() {
        jdbc.update("DELETE FROM lesson");
    }

    @BeforeEach
    void copyProfiles() throws Exception {
        removeLessons();
        profiles.on("""
                {"id":"%s","role":"STUDENT","name":"Aliya Nurlanova"}""".formatted(ALIYA));
        profiles.on("""
                {"id":"%s","role":"TUTOR","name":"Dana Smith","hourlyRate":25.00}""".formatted(DANA));
    }

    private ResultActions create(String body) throws Exception {
        return mvc.perform(post("/api/v1/lessons").with(student()).contentType(APPLICATION_JSON).content(body));
    }

    @Test
    void lessonKeepsBothIdsAndTheTutorName() throws Exception {
        String body = create("""
                {"businessKey":"LES-2026-0500","subject":"Algebra","tutorId":"%s","studentId":"%s"}"""
                .formatted(DANA, ALIYA))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID lesson = UUID.fromString(json.readTree(body).get("id").asText());

        mvc.perform(get("/api/v1/lessons/{id}", lesson).with(student()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tutorId", is(DANA.toString())))
                .andExpect(jsonPath("$.studentId", is(ALIYA.toString())));
        assertEquals("Dana Smith", jdbc.queryForObject("SELECT tutor FROM lesson WHERE id = ?", String.class, lesson));
    }

    @Test
    void unknownTutorIsNotFoundAndWritesNothing() throws Exception {
        UUID missing = UUID.randomUUID();

        create("""
                {"businessKey":"LES-2026-0501","subject":"Algebra","tutorId":"%s"}""".formatted(missing))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", is("tutor not found: " + missing)));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM lesson", Integer.class));
    }

    @Test
    void unknownStudentIsNotFound() throws Exception {
        create("""
                {"businessKey":"LES-2026-0502","subject":"Algebra","studentId":"%s"}""".formatted(UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("NOT_FOUND")));
    }

    // the same catalog.profiles event twice leaves one copy
    @Test
    void theSameProfileEventTwiceIsOneCopy() throws Exception {
        profiles.on("""
                {"id":"%s","role":"TUTOR","name":"Dana Smith","hourlyRate":25.00}""".formatted(DANA));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM tutor_copy WHERE id = ?", Integer.class, DANA));
    }
}
