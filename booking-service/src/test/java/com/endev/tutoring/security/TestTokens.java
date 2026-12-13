package com.endev.tutoring.security;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;

import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

// MockMvc stand-ins for the dev users' tokens. Nothing is signed: jwt() puts an already checked token
// into the request. A call without one of these is anonymous. Each carries "pid", the profile id that
// auth-service puts in a real token; tests that need the profile create it with these same ids.
public final class TestTokens {

    public static final UUID ALIYA = UUID.fromString("a11a0000-0000-4000-8000-000000000001");
    public static final UUID DANA = UUID.fromString("da7a0000-0000-4000-8000-000000000002");
    public static final UUID TIMUR = UUID.fromString("71e00000-0000-4000-8000-000000000003");

    private TestTokens() {
    }

    public static JwtRequestPostProcessor student() {
        return as("aliya", "STUDENT", ALIYA);
    }

    public static JwtRequestPostProcessor tutor() {
        return as("dana", "TUTOR", DANA);
    }

    public static JwtRequestPostProcessor otherTutor() {
        return as("timur", "TUTOR", TIMUR);
    }

    private static JwtRequestPostProcessor as(String username, String role, UUID profileId) {
        return jwt().jwt(token -> token.subject(username).claim(Caller.PROFILE_ID, profileId.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
