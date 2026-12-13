package com.endev.tutoring.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

// Who is calling, read from the checked token and never from a request body:
//  - username:  the "sub" claim
//  - role:      STUDENT or TUTOR, from the "roles" claim
//  - profileId: the "pid" claim, the caller's student id or tutor id. auth-service puts it in the token,
//               so catalog and booking know whose lesson or profile it is without asking auth-service.
public record Caller(String username, String role, UUID profileId) {

    public static final String PROFILE_ID = "pid";
    private static final String ROLE_PREFIX = "ROLE_";

    public static Caller from(Authentication authentication) {
        String role = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith(ROLE_PREFIX))
                .map(authority -> authority.substring(ROLE_PREFIX.length()))
                .findFirst()
                .orElse(null);
        UUID profileId = null;
        if (authentication.getPrincipal() instanceof Jwt jwt && jwt.getClaimAsString(PROFILE_ID) != null) {
            profileId = UUID.fromString(jwt.getClaimAsString(PROFILE_ID));
        }
        return new Caller(authentication.getName(), role, profileId);
    }

    public boolean isTutor() {
        return ApiSecurity.TUTOR.equals(role);
    }

    public boolean isStudent() {
        return ApiSecurity.STUDENT.equals(role);
    }
}
