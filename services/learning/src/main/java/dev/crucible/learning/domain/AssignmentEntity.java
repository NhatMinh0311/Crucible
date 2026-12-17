package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "assignments")
public class AssignmentEntity {

    @Id
    private UUID id;

    @Column(name = "class_id", nullable = false)
    private UUID classId;

    @Column(name = "lab_id", nullable = false)
    private UUID labId;

    @Column(name = "version_id")
    private UUID versionId;

    @Column(nullable = false, length = 255)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "late_policy", nullable = false, length = 32)
    private LatePolicy latePolicy = LatePolicy.REJECT;

    @Column(name = "late_penalty_per_day", nullable = false, precision = 5, scale = 4)
    private BigDecimal latePenaltyPerDay = BigDecimal.ZERO;

    @Column(name = "max_late_days", nullable = false)
    private int maxLateDays = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public AssignmentEntity() {
    }

    public AssignmentEntity(UUID classId,
                            UUID labId,
                            UUID versionId,
                            String title,
                            String description,
                            Instant dueAt,
                            int maxAttempts,
                            LatePolicy latePolicy,
                            BigDecimal latePenaltyPerDay,
                            int maxLateDays) {
        this.id = UUID.randomUUID();
        this.classId = classId;
        this.labId = labId;
        this.versionId = versionId;
        this.title = title;
        this.description = description;
        this.dueAt = dueAt;
        this.maxAttempts = maxAttempts;
        this.latePolicy = latePolicy != null ? latePolicy : LatePolicy.REJECT;
        this.latePenaltyPerDay = latePenaltyPerDay != null ? latePenaltyPerDay : BigDecimal.ZERO;
        this.maxLateDays = maxLateDays;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getClassId() {
        return classId;
    }

    public void setClassId(UUID classId) {
        this.classId = classId;
    }

    public UUID getLabId() {
        return labId;
    }

    public void setLabId(UUID labId) {
        this.labId = labId;
    }

    public UUID getVersionId() {
        return versionId;
    }

    public void setVersionId(UUID versionId) {
        this.versionId = versionId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Instant getDueAt() {
        return dueAt;
    }

    public void setDueAt(Instant dueAt) {
        this.dueAt = dueAt;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public LatePolicy getLatePolicy() {
        return latePolicy;
    }

    public void setLatePolicy(LatePolicy latePolicy) {
        this.latePolicy = latePolicy;
    }

    public BigDecimal getLatePenaltyPerDay() {
        return latePenaltyPerDay;
    }

    public void setLatePenaltyPerDay(BigDecimal latePenaltyPerDay) {
        this.latePenaltyPerDay = latePenaltyPerDay;
    }

    public int getMaxLateDays() {
        return maxLateDays;
    }

    public void setMaxLateDays(int maxLateDays) {
        this.maxLateDays = maxLateDays;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
