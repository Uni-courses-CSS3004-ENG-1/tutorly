package com.endev.tutoring.service;

import com.endev.tutoring.exception.DuplicateEmailException;
import com.endev.tutoring.exception.StudentNotFoundException;
import com.endev.tutoring.mapper.StudentMapper;
import com.endev.tutoring.messaging.KafkaProducer;
import com.endev.tutoring.messaging.ProfileCreated;
import com.endev.tutoring.messaging.Topics;
import com.endev.tutoring.model.Student;
import com.endev.tutoring.repository.StudentRepository;
import com.endev.tutoring.security.ApiSecurity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class StudentService {

    private final StudentRepository students;
    private final KafkaProducer kafkaProducer;

    public StudentService(StudentRepository students, KafkaProducer kafkaProducer) {
        this.students = students;
        this.kafkaProducer = kafkaProducer;
    }

    // POST /api/v1/students: a student without an account, with a new id
    @Transactional
    public Student create(String name, String email) {
        return create(new Student(UUID.randomUUID(), name, email));
    }

    // save the student, then send a catalog.profiles event (booking shows the name on lessons)
    @Transactional
    public Student create(Student student) {
        try {
            students.insert(StudentMapper.toEntity(student));
            // flush inside the try, so a taken email is caught here and not at commit
            students.flush();
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolation.is(e)) {
                throw new DuplicateEmailException(student.email());
            }
            throw e;
        }
        kafkaProducer.sendEvent(Topics.PROFILES, student.id(),
                new ProfileCreated(student.id(), ApiSecurity.STUDENT, student.name(), null));
        return student;
    }

    @Transactional(readOnly = true)
    public boolean exists(UUID id) {
        return students.find(id).isPresent();
    }

    @Transactional(readOnly = true)
    public Student find(UUID id) {
        return students.find(id)
                .map(StudentMapper::toStudent)
                .orElseThrow(() -> new StudentNotFoundException(id));
    }
}
