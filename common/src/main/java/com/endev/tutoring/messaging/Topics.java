package com.endev.tutoring.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

// The three Kafka topics, who writes and who reads them:
//
// | Topic               | Written by      | Read by          | Means                                  |
// | accounts.registered | auth-service    | catalog-service  | someone signed up: make their profile  |
// | catalog.profiles    | catalog-service | booking-service  | a tutor or student exists: copy them   |
// | lessons.completed   | booking-service | catalog-service  | a lesson took place: count it          |
//
// Every service creates all three at startup (creating one that exists does nothing).
// Three partitions each, so two copies of a service share the work. "compact" keeps the newest event
// per key for good, so a service that starts later can still read every profile.
@Configuration
public class Topics {

    public static final String ACCOUNTS_REGISTERED = "accounts.registered";
    public static final String PROFILES = "catalog.profiles";
    public static final String LESSONS_COMPLETED = "lessons.completed";

    @Bean
    KafkaAdmin.NewTopics allTopics() {
        return new KafkaAdmin.NewTopics(topic(ACCOUNTS_REGISTERED), topic(PROFILES), topic(LESSONS_COMPLETED));
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(1).compact().build();
    }
}
