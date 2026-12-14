package com.endev.tutoring.service;

import com.endev.tutoring.entity.LessonEntity;
import com.endev.tutoring.exception.LessonNotFoundException;
import com.endev.tutoring.exception.LessonTransitionException;
import com.endev.tutoring.exception.NotYourLessonException;
import com.endev.tutoring.mapper.LessonMapper;
import com.endev.tutoring.model.Lesson;
import com.endev.tutoring.model.LessonStatus;
import com.endev.tutoring.messaging.LessonCompleted;
import com.endev.tutoring.messaging.KafkaProducer;
import com.endev.tutoring.messaging.Topics;
import com.endev.tutoring.repository.LessonRepository;
import com.endev.tutoring.security.Caller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

// Status changes on a stored lesson. The lesson rules stay plain Java in rule/; this class only
// loads the row, checks it is the caller's lesson, asks the rules, and writes the new status.
//
// | Move     | From -> to              | Who                                   | Money          |
// | confirm  | REQUESTED -> CONFIRMED  | TUTOR (the locked action)             | hold (HTTP)    |
// | complete | CONFIRMED -> COMPLETED  | TUTOR                                 | hold released  |
//                                    (and a lessons.completed event, so the catalogue counts it)
// | cancel   | REQUESTED/CONFIRMED ->  | the lesson's TUTOR or its STUDENT     | refund if held |
//
// Every @PreAuthorize below is the same role as its URL rule in SecurityConfig: a second lock.
@Service
public class LessonWorkflowService {

    private static final Logger log = LoggerFactory.getLogger(LessonWorkflowService.class);

    private final LessonRepository lessons;
    private final LessonService moves;
    private final KafkaProducer kafkaProducer;

    public LessonWorkflowService(LessonRepository lessons, LessonService moves, KafkaProducer kafkaProducer) {
        this.lessons = lessons;
        this.moves = moves;
        this.kafkaProducer = kafkaProducer;
    }

    // The actor is read from the checked token by the controller, never from a field of a request body.
    @Transactional
    @PreAuthorize("hasRole('TUTOR')")
    public Lesson confirm(UUID id, Caller actor) {
        return move(id, actor, LessonStatus.CONFIRMED, false);
    }

    @Transactional
    @PreAuthorize("hasRole('TUTOR')")
    public Lesson complete(UUID id, Caller actor) {
        return move(id, actor, LessonStatus.COMPLETED, false);
    }

    // a student may cancel their own booking too
    @Transactional
    @PreAuthorize("hasAnyRole('STUDENT', 'TUTOR')")
    public Lesson cancel(UUID id, Caller actor) {
        return move(id, actor, LessonStatus.CANCELLED, true);
    }

    private Lesson move(UUID id, Caller actor, LessonStatus to, boolean studentMayDoIt) {
        if (actor == null || actor.username() == null || actor.username().isBlank()) {
            throw new IllegalArgumentException("actor must not be blank");
        }
        LessonEntity row = lessons.find(id).orElseThrow(() -> new LessonNotFoundException(id));
        checkItIsTheirLesson(row, actor, studentMayDoIt);
        Lesson lesson = LessonMapper.toLesson(row);
        // A retry of a move that already happened (the page resent confirm): answer with the row
        // and call nobody, so the student's money is never held twice.
        if (lesson.status() == to) {
            return lesson;
        }
        try {
            // the rules, then the payment call. The hold is REQUIRED: if it throws DownstreamUnavailable
            // or DownstreamRejected, the next line never runs and the row stays REQUESTED.
            moves.move(lesson.businessKey(), lesson.status(), to);
        } catch (IllegalStateException refused) {
            throw new LessonTransitionException(refused.getMessage());
        }
        row.setStatus(LessonMapper.toText(to));
        lessons.flush();
        // tell catalog-service, through Kafka, so the catalogue counts the lesson
        if (to == LessonStatus.COMPLETED && row.getTutorId() != null) {
            kafkaProducer.sendEvent(Topics.LESSONS_COMPLETED, id, new LessonCompleted(id, row.getTutorId()));
        }
        log.info("lesson {} {} by {}", lesson.businessKey().value(), to.name().toLowerCase(Locale.ROOT),
                actor.username());
        return LessonMapper.toLesson(row);
    }

    // On top of the role: a lesson booked with a tutor belongs to that tutor (and, for cancel, to its
    // student). A lesson with no tutor yet, made by POST /api/v1/lessons, is decided by the role alone.
    // Whose lesson it is comes from the token's profile id: a tutor's pid is their tutor id, a student's
    // pid is their student id.
    private void checkItIsTheirLesson(LessonEntity row, Caller actor, boolean studentMayDoIt) {
        if (row.getTutorId() == null) {
            return;
        }
        boolean myTeaching = actor.isTutor() && row.getTutorId().equals(actor.profileId());
        boolean myBooking = studentMayDoIt && actor.isStudent() && row.getStudentId() != null
                && row.getStudentId().equals(actor.profileId());
        if (!myTeaching && !myBooking) {
            throw new NotYourLessonException();
        }
    }
}
