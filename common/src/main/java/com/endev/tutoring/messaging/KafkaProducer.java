package com.endev.tutoring.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

// Sends one event to Kafka: the key is the tutor, student or lesson id, the value is the event as JSON.
// A service calls this right after it saved its own row, for example:
//     kafkaProducer.sendEvent(Topics.PROFILES, tutor.id(), new ProfileCreated(...));
// Tests have no Kafka, so they switch sending off with app.kafka.enabled=false.
@Service
public class KafkaProducer {

    private final Logger log = LoggerFactory.getLogger(KafkaProducer.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper json;
    private final boolean enabled;

    public KafkaProducer(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper json,
                         @Value("${app.kafka.enabled:true}") boolean enabled) {
        this.kafkaTemplate = kafkaTemplate;
        this.json = json;
        this.enabled = enabled;
    }

    public void sendEvent(String topic, Object key, Object event) {
        if (!enabled) {
            log.info("Kafka is off, not sending {} key={}", topic, key);
            return;
        }
        try {
            kafkaTemplate.send(topic, key.toString(), json.writeValueAsString(event));
            log.info("Sent {} key={}", topic, key);
        } catch (Exception e) {
            log.error("Error sending {} key={}: {}", topic, key, e.getMessage());
        }
    }
}
