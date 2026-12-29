package dev.crucible.learning.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "cheating_signals")
public class CheatingSignalEntity {

    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Enumerated(EnumType.STRING)
    @Column(name = "signal_type", nullable = false, length = 32)
    private CheatingSignalType signalType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> evidence = new LinkedHashMap<>();

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt = Instant.now();

    public CheatingSignalEntity() {
    }

    public CheatingSignalEntity(UUID examId, UUID userId, UUID attemptId,
                                CheatingSignalType signalType, Map<String, Object> evidence, Instant detectedAt) {
        this.id = UUID.randomUUID();
        this.examId = examId;
        this.userId = userId;
        this.attemptId = attemptId;
        this.signalType = signalType;
        this.evidence = evidence != null ? new LinkedHashMap<>(evidence) : new LinkedHashMap<>();
        this.detectedAt = detectedAt != null ? detectedAt : Instant.now();
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getExamId() { return examId; }
    public void setExamId(UUID examId) { this.examId = examId; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public UUID getAttemptId() { return attemptId; }
    public void setAttemptId(UUID attemptId) { this.attemptId = attemptId; }
    public CheatingSignalType getSignalType() { return signalType; }
    public void setSignalType(CheatingSignalType signalType) { this.signalType = signalType; }
    public Map<String, Object> getEvidence() { return evidence; }
    public void setEvidence(Map<String, Object> evidence) {
        this.evidence = evidence != null ? new LinkedHashMap<>(evidence) : new LinkedHashMap<>();
    }
    public Instant getDetectedAt() { return detectedAt; }
    public void setDetectedAt(Instant detectedAt) { this.detectedAt = detectedAt; }
}
