package com.endev.tutoring.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

// One row of tutor_copy (V1): what booking needs to know about a tutor, copied from catalog.profiles.
@Entity
@Table(name = "tutor_copy")
public class TutorCopyEntity {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(name = "hourly_rate", nullable = false)
    private BigDecimal hourlyRate;

    protected TutorCopyEntity() {
    }

    public TutorCopyEntity(UUID id, String name, BigDecimal hourlyRate) {
        this.id = id;
        this.name = name;
        this.hourlyRate = hourlyRate;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getHourlyRate() {
        return hourlyRate;
    }
}
