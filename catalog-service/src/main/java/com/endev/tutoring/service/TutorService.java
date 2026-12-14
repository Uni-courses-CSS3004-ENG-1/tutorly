package com.endev.tutoring.service;

import com.endev.tutoring.exception.DuplicateEmailException;
import com.endev.tutoring.exception.TutorNotFoundException;
import com.endev.tutoring.mapper.TutorMapper;
import com.endev.tutoring.messaging.KafkaProducer;
import com.endev.tutoring.messaging.ProfileCreated;
import com.endev.tutoring.messaging.Topics;
import com.endev.tutoring.model.Tutor;
import com.endev.tutoring.model.TutorCard;
import com.endev.tutoring.repository.TaughtLessonRepository;
import com.endev.tutoring.repository.TutorRepository;
import com.endev.tutoring.security.ApiSecurity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TutorService {

    private final TutorRepository tutors;
    private final TaughtLessonRepository taught;
    private final KafkaProducer kafkaProducer;

    public TutorService(TutorRepository tutors, TaughtLessonRepository taught, KafkaProducer kafkaProducer) {
        this.tutors = tutors;
        this.taught = taught;
        this.kafkaProducer = kafkaProducer;
    }

    // POST /api/v1/tutors: a tutor without an account, with a new id
    @Transactional
    public Tutor create(String name, String email, String subject, BigDecimal hourlyRate) {
        return create(new Tutor(UUID.randomUUID(), name, email, subject, hourlyRate, ""));
    }

    // Save the tutor, then send a catalog.profiles event: booking-service learns the
    // tutor's name and price from that event, and can then book them.
    @Transactional
    public Tutor create(Tutor tutor) {
        try {
            tutors.insert(TutorMapper.toEntity(tutor));
            // flush inside the try, so a taken email is caught here and not at commit
            tutors.flush();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolation.is(e)) {
                throw new DuplicateEmailException(tutor.email());
            }
            throw e;
        }
        kafkaProducer.sendEvent(Topics.PROFILES, tutor.id(),
                new ProfileCreated(tutor.id(), ApiSecurity.TUTOR, tutor.name(), tutor.hourlyRate()));
        return tutor;
    }

    @Transactional(readOnly = true)
    public boolean exists(UUID id) {
        return tutors.find(id).isPresent();
    }

    // every tutor, A to Z, with their completed-lesson count for the public catalogue
    @Transactional(readOnly = true)
    public List<TutorCard> catalogue() {
        Map<UUID, Long> counts = taught.countByTutor();
        return tutors.findAll().stream()
                .map(TutorMapper::toTutor)
                .map(tutor -> new TutorCard(tutor, counts.getOrDefault(tutor.id(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public Tutor find(UUID id) {
        return tutors.find(id)
                .map(TutorMapper::toTutor)
                .orElseThrow(() -> new TutorNotFoundException(id));
    }

    // a lessons.completed event: the lesson counts once on the tutor's card, however often it arrives
    @Transactional
    public void countLesson(UUID lessonId, UUID tutorId) {
        taught.add(lessonId, tutorId);
    }
}
