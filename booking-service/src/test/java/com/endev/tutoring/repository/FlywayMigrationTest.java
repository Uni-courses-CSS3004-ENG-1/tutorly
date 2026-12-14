package com.endev.tutoring.repository;

import com.endev.tutoring.BookingServiceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = BookingServiceApplication.class)
class FlywayMigrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void allMigrationsAreRecordedAsSuccessfulInOrder() {
        List<Map<String, Object>> history = jdbc.queryForList("""
                SELECT version, description, success
                FROM flyway_schema_history
                WHERE version IS NOT NULL
                ORDER BY installed_rank
                """);

        // booking-db's own migrations: the profile copies, the lesson table, the old outbox and its removal
        assertEquals(4, history.size());
        assertAll(
                () -> assertEquals("1", history.get(0).get("version")),
                () -> assertEquals("create profile copies", history.get(0).get("description")),
                () -> assertEquals("2", history.get(1).get("version")),
                () -> assertEquals("create lesson", history.get(1).get("description")),
                () -> assertEquals("3", history.get(2).get("version")),
                () -> assertEquals("create outbox", history.get(2).get("description")),
                () -> assertEquals("4", history.get(3).get("version")),
                () -> assertEquals("drop outbox", history.get(3).get("description")),
                () -> history.forEach(row -> assertEquals(Boolean.TRUE, row.get("success"))));
    }

    @Test
    void oldSchemaSqlIsNotOnTheClasspath() {
        assertFalse(new ClassPathResource("db/schema.sql").exists());
    }
}
