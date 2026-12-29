package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "regrade_requests")
public class RegradeRequestEntity {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "step_id", length = 128)
    private String stepId;

    @Column(name = "student_reason", nullable = false, columnDefinition = "text")
    private String studentReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RegradeStatus status = RegradeStatus.PENDING;

    @Column(name = "ta_comment", columnDefinition = "text")
    private String taComment;

    @Column(name = "ta_user_id")
    private UUID taUserId;

    @Column(name = "old_score", precision = 10, scale = 2)
    private BigDecimal oldScore;

    @Column(name = "new_score", precision = 10, scale = 2)
    private BigDecimal newScore;

    @Column(name = "decision_reason", columnDefinition = "text")
    private String decisionReason;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getExamId() { return examId; }
    public void setExamId(UUID examId) { this.examId = examId; }
    public UUID getAttemptId() { return attemptId; }
    public void setAttemptId(UUID attemptId) { this.attemptId = attemptId; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public String getStepId() { return stepId; }
    public void setStepId(String stepId) { this.stepId = stepId; }
    public String getStudentReason() { return studentReason; }
    public void setStudentReason(String studentReason) { this.studentReason = studentReason; }
    public RegradeStatus getStatus() { return status; }
    public void setStatus(RegradeStatus status) { this.status = status; }
    public String getTaComment() { return taComment; }
    public void setTaComment(String taComment) { this.taComment = taComment; }
    public UUID getTaUserId() { return taUserId; }
    public void setTaUserId(UUID taUserId) { this.taUserId = taUserId; }
    public BigDecimal getOldScore() { return oldScore; }
    public void setOldScore(BigDecimal oldScore) { this.oldScore = oldScore; }
    public BigDecimal getNewScore() { return newScore; }
    public void setNewScore(BigDecimal newScore) { this.newScore = newScore; }
    public String getDecisionReason() { return decisionReason; }
    public void setDecisionReason(String decisionReason) { this.decisionReason = decisionReason; }
    public UUID getResolvedBy() { return resolvedBy; }
    public void setResolvedBy(UUID resolvedBy) { this.resolvedBy = resolvedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
}
