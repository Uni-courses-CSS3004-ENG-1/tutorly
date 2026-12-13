package com.endev.tutoring.repository;

import com.endev.tutoring.BookingServiceApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(classes = BookingServiceApplication.class)
class SchemaTest {

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void cleanRows() {
        jdbc.update("DELETE FROM lesson");
    }

    @Test
    void validLessonCanBeInserted() {
        String businessKey = "LES-2026-0042";

        jdbc.update("""
                INSERT INTO lesson (id, business_key, status, subject)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), businessKey, "REQUESTED", "Algebra");

        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM lesson WHERE business_key = ?", Integer.class, businessKey);

        assertEquals(1, count);
    }

    @Test
    void unknownStatusIsRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO lesson (id, business_key, status, subject)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), "LES-2026-0042", "PAID", "Algebra"));
    }

    @Test
    void nullBusinessKeyIsRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO lesson (id, business_key, status, subject)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), null, "REQUESTED", "Algebra"));
    }

    @Test
    void duplicateBusinessKeyIsRejected() {
        String businessKey = "LES-2026-0042";
        String insert = """
                INSERT INTO lesson (id, business_key, status, subject)
                VALUES (?, ?, ?, ?)
                """;

        jdbc.update(insert, UUID.randomUUID(), businessKey, "REQUESTED", "Algebra");

        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update(insert, UUID.randomUUID(), businessKey, "CONFIRMED", "Algebra"));
    }

    // an INSERT written before V2 does not name tutor; the default fills it, as it filled old rows
    @Test
    void rowWithoutTutorGetsTheDefault() {
        jdbc.update("""
                INSERT INTO lesson (id, business_key, status, subject)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), "LES-2026-0042", "REQUESTED", "Algebra");

        assertEquals("UNASSIGNED", jdbc.queryForObject(
                "SELECT tutor FROM lesson WHERE business_key = ?", String.class, "LES-2026-0042"));
    }

    // the default only applies when the column is left out; an explicit null is rejected
    @Test
    void nullTutorIsRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                INSERT INTO lesson (id, business_key, status, subject, tutor)
                VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), "LES-2026-0042", "REQUESTED", "Algebra", null));
    }
}
