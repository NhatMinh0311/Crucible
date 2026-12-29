package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incident_reports")
public class IncidentReportEntity {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Column(name = "cheating_signal_id")
    private UUID cheatingSignalId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private IncidentStatus status = IncidentStatus.PROPOSED;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_conclusion", length = 32)
    private IncidentConclusion proposedConclusion;

    @Column(name = "proposed_reason", columnDefinition = "text")
    private String proposedReason;

    @Column(name = "proposed_by")
    private UUID proposedBy;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private IncidentConclusion conclusion;

    @Column(columnDefinition = "text")
    private String reason;

    @Column(name = "previous_score", precision = 10, scale = 2)
    private BigDecimal previousScore;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "decided_at")
    private Instant decidedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getExamId() { return examId; }
    public void setExamId(UUID examId) { this.examId = examId; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public UUID getAttemptId() { return attemptId; }
    public void setAttemptId(UUID attemptId) { this.attemptId = attemptId; }
    public UUID getCheatingSignalId() { return cheatingSignalId; }
    public void setCheatingSignalId(UUID cheatingSignalId) { this.cheatingSignalId = cheatingSignalId; }
    public IncidentStatus getStatus() { return status; }
    public void setStatus(IncidentStatus status) { this.status = status; }
    public IncidentConclusion getProposedConclusion() { return proposedConclusion; }
    public void setProposedConclusion(IncidentConclusion proposedConclusion) { this.proposedConclusion = proposedConclusion; }
    public String getProposedReason() { return proposedReason; }
    public void setProposedReason(String proposedReason) { this.proposedReason = proposedReason; }
    public UUID getProposedBy() { return proposedBy; }
    public void setProposedBy(UUID proposedBy) { this.proposedBy = proposedBy; }
    public IncidentConclusion getConclusion() { return conclusion; }
    public void setConclusion(IncidentConclusion conclusion) { this.conclusion = conclusion; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public BigDecimal getPreviousScore() { return previousScore; }
    public void setPreviousScore(BigDecimal previousScore) { this.previousScore = previousScore; }
    public UUID getDecidedBy() { return decidedBy; }
    public void setDecidedBy(UUID decidedBy) { this.decidedBy = decidedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
}
