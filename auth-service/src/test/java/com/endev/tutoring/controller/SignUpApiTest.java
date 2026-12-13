package com.endev.tutoring.controller;

import com.endev.tutoring.AuthServiceApplication;
import com.fasterxml.jackson.databind.JsonNode;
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

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// POST /api/v1/auth/register against PostgreSQL: the account and its accounts.registered event are one
// transaction, the password is stored as a BCrypt hash, and the answer is a token like login's.
// The profile row itself is catalog-service's job (ProfileServiceTest there); here the event is read
// from the outbox table, where it waits for Kafka.
@SpringBootTest(classes = AuthServiceApplication.class)
@AutoConfigureMockMvc
class SignUpApiTest {

    private static final String STUDENT = """
            {"username":"test-madina","password":"correct-horse","role":"STUDENT",
             "name":"Madina Sultan","email":"madina@signup.test"}""";
    private static final String TUTOR = """
            {"username":"test-ruslan","password":"correct-horse","role":"TUTOR",
             "name":"Ruslan Ospanov","email":"ruslan@signup.test",
             "subject":"Biology","hourlyRate":20.00,"bio":"Cells, genes and ecosystems."}""";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @AfterEach
    void removeTestAccounts() {
        cleanTestAccounts();
    }

    @BeforeEach
    void cleanTestAccounts() {
        jdbc.update("DELETE FROM app_user WHERE username LIKE 'test-%' OR username LIKE '%@signup.test'");
        jdbc.update("DELETE FROM outbox WHERE payload LIKE '%@signup.test%'");
    }

    // the accounts.registered events waiting in the outbox for this email
    private int events(String email) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox WHERE topic = 'accounts.registered' AND payload LIKE ?",
                Integer.class, "%\"" + email + "\"%");
    }

    private ResultActions register(String body) throws Exception {
        return mvc.perform(post("/api/v1/auth/register").contentType(APPLICATION_JSON).content(body));
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    @Test
    void aStudentSignsUpAndIsLoggedIn() throws Exception {
        String body = register(STUDENT)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/account"))
                .andExpect(jsonPath("$.tokenType", is("Bearer")))
                .andExpect(jsonPath("$.expiresIn", is(900)))
                .andReturn().getResponse().getContentAsString();
        String bearer = "Bearer " + json.readTree(body).get("accessToken").asText();

        mvc.perform(get("/api/me").header("Authorization", bearer))
                .andExpect(jsonPath("$.username", is("test-madina")))
                .andExpect(jsonPath("$.authorities", contains("ROLE_STUDENT")));

        String hash = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE username = 'test-madina'",
                String.class);
        assertAll(
                () -> assertTrue(hash.startsWith("{bcrypt}$2"), hash),
                () -> assertFalse(hash.contains("correct-horse")),
                () -> assertFalse(body.contains("correct-horse")));
    }

    // the event catalog-service makes the profile from: the account's profile id and the form's fields
    @Test
    void aTutorSignUpLeavesOneEventForTheCatalogue() throws Exception {
        register(TUTOR).andExpect(status().isCreated());

        UUID tutorId = jdbc.queryForObject("SELECT tutor_id FROM app_user WHERE username = 'test-ruslan'", UUID.class);
        Map<String, Object> event = jdbc.queryForMap(
                "SELECT event_key, payload, sent_at FROM outbox WHERE topic = 'accounts.registered' AND event_key = ?",
                tutorId.toString());
        JsonNode payload = json.readTree((String) event.get("payload"));
        assertAll(
                () -> assertEquals(tutorId.toString(), payload.get("profileId").asText()),
                () -> assertEquals("TUTOR", payload.get("role").asText()),
                () -> assertEquals("Ruslan Ospanov", payload.get("name").asText()),
                () -> assertEquals("ruslan@signup.test", payload.get("email").asText()),
                () -> assertEquals("Biology", payload.get("subject").asText()),
                () -> assertEquals(0, new BigDecimal("20.00").compareTo(payload.get("hourlyRate").decimalValue())),
                () -> assertEquals("Cells, genes and ecosystems.", payload.get("bio").asText()),
                // the relay is off in tests: the row is still waiting to be sent
                () -> assertNull(event.get("sent_at")),
                // nothing about the password leaves auth-service
                () -> assertFalse(((String) event.get("payload")).contains("correct-horse")),
                () -> assertFalse(((String) event.get("payload")).contains("bcrypt")));
    }

    @Test
    void theNewAccountLogsInWithItsPassword() throws Exception {
        register(STUDENT).andExpect(status().isCreated());

        mvc.perform(post("/api/v1/auth/login").contentType(APPLICATION_JSON)
                        .content("{\"username\":\"test-madina\",\"password\":\"correct-horse\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/login").contentType(APPLICATION_JSON)
                        .content("{\"username\":\"test-madina\",\"password\":\"wrong-horse\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message", is("bad username or password")));
    }

    // the page signs people up with only an email and a password
    @Test
    void signUpWithoutAUsernameThenLogInWithTheEmail() throws Exception {
        register("""
                {"password":"correct-horse","role":"STUDENT","name":"Email Only","email":"Email.Only@Signup.Test"}""")
                .andExpect(status().isCreated());

        mvc.perform(post("/api/v1/auth/login").contentType(APPLICATION_JSON)
                        .content("{\"username\":\"email.only@signup.test\",\"password\":\"correct-horse\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/login").contentType(APPLICATION_JSON)
                        .content("{\"username\":\"EMAIL.ONLY@signup.test\",\"password\":\"wrong-horse\"}"))
                .andExpect(status().isUnauthorized());
        assertEquals(1, count("SELECT count(*) FROM app_user WHERE username = 'email.only@signup.test'"));
    }

    @Test
    void aTakenUsernameIs409AndWritesNoProfile() throws Exception {
        register(STUDENT).andExpect(status().isCreated());

        register(STUDENT.replace("madina@signup.test", "other@signup.test"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("DUPLICATE")))
                .andExpect(jsonPath("$.message", is("username already taken: test-madina")));
        assertEquals(0, events("other@signup.test"), "a refused sign-up announces no profile");
    }

    @Test
    void aDevUsernameIsTakenToo() throws Exception {
        register(STUDENT.replace("test-madina", "aliya"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", is("username already taken: aliya")));
    }

    @Test
    void aTakenEmailIs409AndWritesNoAccount() throws Exception {
        register(STUDENT).andExpect(status().isCreated());

        register(STUDENT.replace("test-madina", "test-madina2"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", is("email already exists: madina@signup.test")));
        assertAll(
                () -> assertEquals(0, count("SELECT count(*) FROM app_user WHERE username = 'test-madina2'")),
                () -> assertEquals(1, events("madina@signup.test"), "only the first sign-up's event"));
    }

    @Test
    void aTutorWithoutASubjectIs400AndWritesNothing() throws Exception {
        register(TUTOR.replace("\"subject\":\"Biology\",", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION")))
                .andExpect(jsonPath("$.message", is("subject is required for a tutor")));
        assertAll(
                () -> assertEquals(0, count("SELECT count(*) FROM app_user WHERE username = 'test-ruslan'")),
                () -> assertEquals(0, events("ruslan@signup.test")));
    }

    @Test
    void badFieldsAre400() throws Exception {
        register(STUDENT.replace("correct-horse", "short"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("password size must be between 8 and 72")));
        register(STUDENT.replace("\"STUDENT\"", "\"ADMIN\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("role must be STUDENT or TUTOR")));
        register(STUDENT.replace("test-madina", "Test Madina"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is(
                        "username must be 3-32 characters: lowercase letters, digits, dot, dash or underscore")));
        assertEquals(0, events("madina@signup.test"));
    }
}
