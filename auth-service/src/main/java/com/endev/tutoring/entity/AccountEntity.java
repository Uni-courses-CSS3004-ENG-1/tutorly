package com.endev.tutoring.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

// One row of the app_user table (V1): a login. The password column only ever holds a BCrypt hash.
@Entity
@Table(name = "app_user")
public class AccountEntity {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true)
    private String username;

    // what people type to log in; stored in lower case
    @Column(nullable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    // STUDENT or TUTOR, the same words as the CHECK constraint
    @Column(nullable = false)
    private String role;

    @Column(name = "student_id")
    private UUID studentId;

    @Column(name = "tutor_id")
    private UUID tutorId;

    @Column(name = "created_at", insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public UUID getStudentId() {
        return studentId;
    }

    public void setStudentId(UUID studentId) {
        this.studentId = studentId;
    }

    public UUID getTutorId() {
        return tutorId;
    }

    public void setTutorId(UUID tutorId) {
        this.tutorId = tutorId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
