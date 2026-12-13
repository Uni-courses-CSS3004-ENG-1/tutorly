package com.endev.tutoring.messaging;

import com.endev.tutoring.entity.StudentCopyEntity;
import com.endev.tutoring.entity.TutorCopyEntity;
import com.endev.tutoring.repository.ProfileCopyRepository;
import com.endev.tutoring.security.ApiSecurity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// catalog.profiles -> booking's copy of the tutor or student. After this, the tutor can be booked.
@Component
public class ProfileCreatedListener {

    private static final Logger log = LoggerFactory.getLogger(ProfileCreatedListener.class);

    private final ProfileCopyRepository copies;
    private final ObjectMapper json;

    public ProfileCreatedListener(ProfileCopyRepository copies, ObjectMapper json) {
        this.copies = copies;
        this.json = json;
    }

    @KafkaListener(topics = Topics.PROFILES)
    @Transactional
    public void on(String payload) throws JsonProcessingException {
        ProfileCreated profile = json.readValue(payload, ProfileCreated.class);
        if (ApiSecurity.TUTOR.equals(profile.role())) {
            copies.save(new TutorCopyEntity(profile.id(), profile.name(), profile.hourlyRate()));
        } else {
            copies.save(new StudentCopyEntity(profile.id(), profile.name()));
        }
        log.info("copied {} {}", profile.role(), profile.id());
    }
}
