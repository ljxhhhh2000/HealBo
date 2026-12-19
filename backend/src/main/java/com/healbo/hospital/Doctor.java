package com.healbo.hospital;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "doctor")
public class Doctor {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "department_id", nullable = false)
    private Long departmentId;
    private String name;
    private String title;
    private String specialty;
    private boolean active;
    private Instant createdAt;
    private Instant updatedAt;

    protected Doctor() {}

    public Doctor(Long departmentId, String name, String title, String specialty) {
        this.departmentId = departmentId;
        this.name = name;
        this.title = title;
        this.specialty = specialty;
        this.active = true;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public Long getId() { return id; }
    public Long getDepartmentId() { return departmentId; }
    public String getName() { return name; }
    public String getTitle() { return title; }
    public String getSpecialty() { return specialty; }
    public boolean isActive() { return active; }

    public void activate() {
        active = true;
        updatedAt = Instant.now();
    }

    public void deactivate() {
        this.active = false;
        this.updatedAt = Instant.now();
    }
}
