package com.endev.tutoring.controller;

import com.endev.tutoring.AuthServiceApplication;
import com.endev.tutoring.security.JwtConfig;
import com.endev.tutoring.security.JwtProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.SecretKey;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// auth-service's part of the marker's path: dev users, BCrypt, a real signed token, the chain and
// PostgreSQL. What the other services do with the token is in their own tests and in e2e/smoke.sh.
@SpringBootTest(classes = AuthServiceApplication.class)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AuthFlowTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private SecretKey jwtKey;

    @Autowired
    private JwtProperties jwtProperties;

    private String login(String username, String password) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(APPLICATION_JSON)
                        .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("accessToken").asText();
    }

    private Jwt read(String token) {
        return JwtConfig.decoder(jwtKey, jwtProperties.issuer()).decode(token);
    }

    @Test
    void theTokenNamesTheCallerTheirRoleAndTheirProfile(CapturedOutput output) throws Exception {
        String student = login("aliya", "student-dev");
        String tutor = login("dana", "tutor-dev");

        mvc.perform(get("/api/me").header("Authorization", "Bearer " + student))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username", is("aliya")))
                .andExpect(jsonPath("$.authorities", contains("ROLE_STUDENT")));
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + tutor))
                .andExpect(jsonPath("$.authorities", contains("ROLE_TUTOR")));

        // "pid" is the profile id from the account row: catalog and booking find the caller with it
        UUID aliyaStudentId = jdbc.queryForObject("SELECT student_id FROM app_user WHERE username = 'aliya'",
                UUID.class);
        UUID danaTutorId = jdbc.queryForObject("SELECT tutor_id FROM app_user WHERE username = 'dana'", UUID.class);
        assertAll(
                () -> assertEquals(aliyaStudentId.toString(), read(student).getClaimAsString("pid")),
                () -> assertEquals(danaTutorId.toString(), read(tutor).getClaimAsString("pid")));

        // logging out is the client dropping its token; the next call has none
        mvc.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("UNAUTHENTICATED")));

        String log = output.getOut();
        assertAll(
                () -> assertTrue(log.contains("login: token issued for dana"), "the log names who logged in"),
                () -> assertFalse(log.contains(tutor), "the log holds no token"),
                () -> assertFalse(log.contains("tutor-dev"), "the log holds no password"));
    }

    // auth-service answers only its own paths; a lesson call that reaches it is refused, never served
    @Test
    void anotherServicesPathIsForbiddenHere() throws Exception {
        String student = login("aliya", "student-dev");

        mvc.perform(get("/api/v1/lessons/mine").header("Authorization", "Bearer " + student))
                .andExpect(status().isForbidden());
    }
}
