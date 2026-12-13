package com.endev.tutoring.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// The transactional outbox. A service never sends to Kafka in the middle of its work: it writes the
// event as a row in its own outbox table, in the SAME transaction as the change itself.
// So either both are saved or neither is: no "account saved but event lost", no "event sent but the
// account rolled back". OutboxRelay then sends the saved rows to Kafka.
@Component
public class Outbox {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public Outbox(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // MANDATORY: called without a transaction this throws, because then the row could be saved
    // while the change it announces is not
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, Object key, Object event) {
        jdbc.update("INSERT INTO outbox (topic, event_key, payload) VALUES (?, ?, ?)",
                topic, key.toString(), toJson(event));
    }

    private String toJson(Object event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("event cannot be written as JSON: " + event.getClass(), e);
        }
    }
}
