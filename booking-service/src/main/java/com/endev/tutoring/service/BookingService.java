package com.endev.tutoring.service;

import com.endev.tutoring.entity.LessonEntity;
import com.endev.tutoring.entity.StudentCopyEntity;
import com.endev.tutoring.entity.TutorCopyEntity;
import com.endev.tutoring.exception.SlotTakenException;
import com.endev.tutoring.exception.StudentNotFoundException;
import com.endev.tutoring.exception.TutorNotFoundException;
import com.endev.tutoring.mapper.LessonMapper;
import com.endev.tutoring.model.Lesson;
import com.endev.tutoring.model.LessonId;
import com.endev.tutoring.model.LessonView;
import com.endev.tutoring.repository.LessonRepository;
import com.endev.tutoring.repository.ProfileCopyRepository;
import com.endev.tutoring.security.Caller;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.Year;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

// A student books a tutor for a time, and anyone signed in sees their own lessons.
// The student is always the caller, found from the token's profile id ("pid"): never a JSON field.
// Names and prices come from booking's own copy of the profiles, not from a call to catalog-service.
@Service
public class BookingService {

    // every lesson is one hour; two lessons of one tutor may not overlap
    static final Duration LESSON_LENGTH = Duration.ofHours(1);

    private final ProfileCopyRepository profiles;
    private final LessonRegistrationService registration;
    private final LessonRepository lessons;

    public BookingService(ProfileCopyRepository profiles, LessonRegistrationService registration,
                          LessonRepository lessons) {
        this.profiles = profiles;
        this.registration = registration;
        this.lessons = lessons;
    }

    // Students only: the same role as the URL rule, a second lock on the same door.
    @Transactional
    @PreAuthorize("hasRole('STUDENT')")
    public LessonView book(Caller me, UUID tutorId, String subject, OffsetDateTime startsAt) {
        TutorCopyEntity tutor = profiles.tutor(tutorId).orElseThrow(() -> new TutorNotFoundException(tutorId));
        // right after sign-up the student's copy may still be on its way from catalog-service
        StudentCopyEntity student = profiles.student(me.profileId())
                .orElseThrow(() -> new StudentNotFoundException(me.profileId()));
        long clashes = lessons.countActiveBetween(tutorId,
                startsAt.minus(LESSON_LENGTH), startsAt.plus(LESSON_LENGTH));
        if (clashes > 0) {
            throw new SlotTakenException();
        }
        Lesson lesson = registration.create(newBusinessKey(), subject, tutorId, student.getId(), startsAt);
        return new LessonView(lesson, tutor.getName(), student.getName(), tutor.getHourlyRate());
    }

    // A tutor sees the lessons booked with them; a student sees the lessons they booked.
    @Transactional(readOnly = true)
    public List<LessonView> mine(Caller me) {
        List<LessonEntity> rows = me.isTutor() ? lessons.findByTutor(me.profileId())
                : lessons.findByStudent(me.profileId());
        return rows.stream().map(row -> {
            BigDecimal price = row.getTutorId() == null ? null
                    : profiles.tutor(row.getTutorId()).map(TutorCopyEntity::getHourlyRate).orElse(null);
            String learner = row.getStudentId() == null ? null
                    : profiles.student(row.getStudentId()).map(StudentCopyEntity::getName).orElse(null);
            return new LessonView(LessonMapper.toLesson(row), row.getTutor(), learner, price);
        }).toList();
    }

    // LES-2026-7F3A9C21: the year and 8 random hex characters. The UNIQUE column is the final guard.
    static LessonId newBusinessKey() {
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return new LessonId("LES-" + Year.now() + "-" + random);
    }
}
