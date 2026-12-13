package com.endev.tutoring.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

// The taught_lesson table (V2): which completed lesson belongs to which tutor.
@Repository
public class TaughtLessonRepository {

    private final JdbcTemplate jdbc;

    public TaughtLessonRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ON CONFLICT DO NOTHING: the same lessons.completed event twice is still counted once
    public void add(UUID lessonId, UUID tutorId) {
        jdbc.update("INSERT INTO taught_lesson (lesson_id, tutor_id) VALUES (?, ?) ON CONFLICT (lesson_id) DO NOTHING",
                lessonId, tutorId);
    }

    // tutor id -> how many lessons they have completed
    public Map<UUID, Long> countByTutor() {
        Map<UUID, Long> counts = new HashMap<>();
        jdbc.query("SELECT tutor_id, count(*) AS taught FROM taught_lesson GROUP BY tutor_id",
                rs -> {
                    counts.put(rs.getObject("tutor_id", UUID.class), rs.getLong("taught"));
                });
        return counts;
    }
}
