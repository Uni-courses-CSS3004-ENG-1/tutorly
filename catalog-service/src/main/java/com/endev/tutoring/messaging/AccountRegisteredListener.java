package com.endev.tutoring.messaging;

import com.endev.tutoring.service.ProfileService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// accounts.registered -> a tutor or student profile. If this throws, Kafka tries again (see Topics).
@Component
public class AccountRegisteredListener {

    private final ProfileService profiles;
    private final ObjectMapper json;

    public AccountRegisteredListener(ProfileService profiles, ObjectMapper json) {
        this.profiles = profiles;
        this.json = json;
    }

    @KafkaListener(topics = Topics.ACCOUNTS_REGISTERED)
    public void on(String payload) throws JsonProcessingException {
        profiles.createFor(json.readValue(payload, AccountRegistered.class));
    }
}
