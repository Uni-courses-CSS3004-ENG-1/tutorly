package com.endev.tutoring.messaging;

import com.endev.tutoring.service.TutorService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// lessons.completed -> one more lesson on the tutor's card in the catalogue.
@Component
public class LessonCompletedListener {

    private final TutorService tutors;
    private final ObjectMapper json;

    public LessonCompletedListener(TutorService tutors, ObjectMapper json) {
        this.tutors = tutors;
        this.json = json;
    }

    @KafkaListener(topics = Topics.LESSONS_COMPLETED)
    public void on(String payload) throws JsonProcessingException {
        LessonCompleted lesson = json.readValue(payload, LessonCompleted.class);
        tutors.countLesson(lesson.lessonId(), lesson.tutorId());
    }
}
