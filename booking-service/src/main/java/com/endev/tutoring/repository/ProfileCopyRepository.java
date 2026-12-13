package com.endev.tutoring.repository;

import com.endev.tutoring.entity.StudentCopyEntity;
import com.endev.tutoring.entity.TutorCopyEntity;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

// tutor_copy and student_copy: booking's own copy of the profiles in catalog-service.
@Repository
public class ProfileCopyRepository {

    private final EntityManager em;

    public ProfileCopyRepository(EntityManager em) {
        this.em = em;
    }

    // merge = insert, or overwrite the row with this id: the same event twice leaves one row
    public void save(TutorCopyEntity tutor) {
        em.merge(tutor);
    }

    public void save(StudentCopyEntity student) {
        em.merge(student);
    }

    public Optional<TutorCopyEntity> tutor(UUID id) {
        return Optional.ofNullable(em.find(TutorCopyEntity.class, id));
    }

    public Optional<StudentCopyEntity> student(UUID id) {
        return Optional.ofNullable(em.find(StudentCopyEntity.class, id));
    }
}
