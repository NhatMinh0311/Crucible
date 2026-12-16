package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "assignment_extensions")
public class AssignmentExtensionEntity {

    @Id
    private UUID id;

    @Column(name = "assignment_id", nullable = false)
    private UUID assignmentId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "extended_due_at", nullable = false)
    private Instant extendedDueAt;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reason;

    @Column(name = "granted_by", nullable = false)
    private UUID grantedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public AssignmentExtensionEntity() {
    }

    public AssignmentExtensionEntity(UUID assignmentId,
                                     UUID userId,
                                     Instant extendedDueAt,
                                     String reason,
                                     UUID grantedBy) {
        this.id = UUID.randomUUID();
        this.assignmentId = assignmentId;
        this.userId = userId;
        this.extendedDueAt = extendedDueAt;
        this.reason = reason;
        this.grantedBy = grantedBy;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getAssignmentId() {
        return assignmentId;
    }

    public void setAssignmentId(UUID assignmentId) {
        this.assignmentId = assignmentId;
    }

    public UUID getUserId() {
        return userId;
    }

    public void setUserId(UUID userId) {
        this.userId = userId;
    }

    public Instant getExtendedDueAt() {
        return extendedDueAt;
    }

    public void setExtendedDueAt(Instant extendedDueAt) {
        this.extendedDueAt = extendedDueAt;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public UUID getGrantedBy() {
        return grantedBy;
    }

    public void setGrantedBy(UUID grantedBy) {
        this.grantedBy = grantedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
