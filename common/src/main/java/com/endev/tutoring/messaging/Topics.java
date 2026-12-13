package com.endev.tutoring.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

// The three Kafka topics, who writes and who reads them:
//
// | Topic               | Written by      | Read by          | Means                                  |
// | accounts.registered | auth-service    | catalog-service  | someone signed up: make their profile  |
// | catalog.profiles    | catalog-service | booking-service  | a tutor or student exists: copy them   |
// | lessons.completed   | booking-service | catalog-service  | a lesson took place: count it          |
//
// Every service creates all of them at startup (creating one that exists does nothing).
// Three partitions each, so two copies of a service share the work; the key keeps one profile's
// or one lesson's events in order. "compact" keeps the newest event per key for good, so a service
// that starts later (or has to rebuild its copy) can still read every profile.
@Configuration
public class Topics {

    public static final String ACCOUNTS_REGISTERED = "accounts.registered";
    public static final String PROFILES = "catalog.profiles";
    public static final String LESSONS_COMPLETED = "lessons.completed";
    // where a message goes after it failed four times; a person reads it, nothing consumes it
    public static final String DEAD_LETTER_SUFFIX = ".DLT";

    private static final Logger log = LoggerFactory.getLogger(Topics.class);

    @Bean
    KafkaAdmin.NewTopics allTopics() {
        return new KafkaAdmin.NewTopics(
                topic(ACCOUNTS_REGISTERED), topic(PROFILES), topic(LESSONS_COMPLETED),
                deadLetters(ACCOUNTS_REGISTERED), deadLetters(PROFILES), deadLetters(LESSONS_COMPLETED));
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(1).compact().build();
    }

    private static NewTopic deadLetters(String name) {
        return TopicBuilder.name(name + DEAD_LETTER_SUFFIX).partitions(1).replicas(1).build();
    }

    // A listener that throws is tried again 3 times, a second apart. If it still fails the message goes
    // to <topic>.DLT and the listener moves on, so one bad message never blocks the ones behind it.
    @Bean
    DefaultErrorHandler kafkaErrors(KafkaTemplate<String, String> kafka) {
        var deadLetters = new DeadLetterPublishingRecoverer(kafka, (record, error) -> {
            log.error("giving up on {} key={}: {}", record.topic(), record.key(), error.getMessage());
            return new TopicPartition(record.topic() + DEAD_LETTER_SUFFIX, -1);
        });
        return new DefaultErrorHandler(deadLetters, new FixedBackOff(1000L, 3));
    }
}
