package com.endev.tutoring.dto;

import com.endev.tutoring.model.Profile;

import java.math.BigDecimal;
import java.util.UUID;

// The signed-in person's own profile. Never the password hash.
public record AccountResponse(String username, String role, String name, String email,
                              UUID studentId, UUID tutorId, String subject, BigDecimal hourlyRate, String bio) {

    public static AccountResponse from(Profile profile) {
        var caller = profile.caller();
        var tutor = profile.tutor();
        return new AccountResponse(caller.username(), caller.role(), profile.name(), profile.email(),
                caller.isTutor() ? null : caller.profileId(), caller.isTutor() ? caller.profileId() : null,
                tutor == null ? null : tutor.subject(),
                tutor == null ? null : tutor.hourlyRate(),
                tutor == null ? null : tutor.bio());
    }
}
