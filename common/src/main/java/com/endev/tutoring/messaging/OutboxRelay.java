package com.endev.tutoring.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.TimeUnit;

// Sends the outbox rows to Kafka, oldest first, a few times a second.
//
//  1. lock up to 50 unsent rows. SKIP LOCKED: when two copies of a service run, each takes
//     different rows, so a row is never sent by both at once.
//  2. send each one and wait for Kafka's "stored".
//  3. mark it sent. If Kafka is down, step 2 throws, the transaction rolls back, nothing is marked,
//     and the next run tries the same rows again. Nothing is lost.
//
// A row can be sent twice (Kafka stored it, then the service died before step 3), so every listener
// is written to be safe when the same event arrives again.
// Tests switch this off with app.outbox.relay=false: they have no Kafka.
@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.outbox.relay", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
    }

    @Scheduled(fixedDelayString = "${app.outbox.interval:300ms}")
    public void sendPending() {
        transaction.executeWithoutResult(status -> {
            List<Row> rows = jdbc.query("""
                            SELECT id, topic, event_key, payload FROM outbox
                            WHERE sent_at IS NULL ORDER BY id LIMIT 50
                            FOR UPDATE SKIP LOCKED""",
                    (rs, i) -> new Row(rs.getLong("id"), rs.getString("topic"), rs.getString("event_key"),
                            rs.getString("payload")));
            for (Row row : rows) {
                send(row);
                jdbc.update("UPDATE outbox SET sent_at = now() WHERE id = ?", row.id());
            }
            // a sent row is kept a day for anyone checking what went out, then removed
            jdbc.update("DELETE FROM outbox WHERE sent_at < now() - interval '1 day'");
        });
    }

    private void send(Row row) {
        try {
            kafka.send(row.topic(), row.key(), row.payload()).get(10, TimeUnit.SECONDS);
            log.info("sent outbox row {} to {} key={}", row.id(), row.topic(), row.key());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while sending to Kafka", e);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka did not take outbox row " + row.id() + ", will retry", e);
        }
    }

    record Row(long id, String topic, String key, String payload) {
    }
}
