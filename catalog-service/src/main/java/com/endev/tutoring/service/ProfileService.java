package com.endev.tutoring.service;

import com.endev.tutoring.exception.AccountNotFoundException;
import com.endev.tutoring.exception.StudentNotFoundException;
import com.endev.tutoring.exception.TutorNotFoundException;
import com.endev.tutoring.messaging.AccountRegistered;
import com.endev.tutoring.model.Profile;
import com.endev.tutoring.model.Student;
import com.endev.tutoring.model.Tutor;
import com.endev.tutoring.security.ApiSecurity;
import com.endev.tutoring.security.Caller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// The profile behind an account: made from auth-service's sign-up event, read by GET /api/v1/account.
@Service
public class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    private final TutorService tutors;
    private final StudentService students;

    public ProfileService(TutorService tutors, StudentService students) {
        this.tutors = tutors;
        this.students = students;
    }

    // An accounts.registered event. The profile gets the id auth-service chose, the one in the token.
    // Kafka may deliver an event twice: if that id already exists, it was this event, and nothing is done.
    @Transactional
    public void createFor(AccountRegistered signUp) {
        if (ApiSecurity.TUTOR.equals(signUp.role())) {
            if (tutors.exists(signUp.profileId())) {
                return;
            }
            tutors.create(new Tutor(signUp.profileId(), signUp.name(), signUp.email(), signUp.subject(),
                    signUp.hourlyRate(), signUp.bio() == null ? "" : signUp.bio()));
        } else {
            if (students.exists(signUp.profileId())) {
                return;
            }
            students.create(new Student(signUp.profileId(), signUp.name(), signUp.email()));
        }
        log.info("profile {} made for a new {} account", signUp.profileId(), signUp.role());
    }

    // The caller's own profile, found by the token's "pid". Right after sign-up the event may still be on
    // its way: then there is no row yet, the answer is 404, and the page asks again a moment later.
    @Transactional(readOnly = true)
    public Profile of(Caller caller) {
        if (caller.profileId() == null) {
            throw new AccountNotFoundException(caller.username());
        }
        try {
            if (caller.isTutor()) {
                Tutor tutor = tutors.find(caller.profileId());
                return new Profile(caller, tutor.name(), tutor.email(), tutor);
            }
            Student student = students.find(caller.profileId());
            return new Profile(caller, student.name(), student.email(), null);
        } catch (TutorNotFoundException | StudentNotFoundException notYet) {
            throw new AccountNotFoundException(caller.username());
        }
    }
}
