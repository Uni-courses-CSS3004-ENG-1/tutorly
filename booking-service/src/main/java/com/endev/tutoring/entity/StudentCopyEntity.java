package com.endev.tutoring.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

// One row of student_copy (V1): a student's name for lesson cards, copied from catalog.profiles.
@Entity
@Table(name = "student_copy")
public class StudentCopyEntity {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    protected StudentCopyEntity() {
    }

    public StudentCopyEntity(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }
}
