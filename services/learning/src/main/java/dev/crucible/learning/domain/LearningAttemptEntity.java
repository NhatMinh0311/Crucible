package dev.crucible.learning.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "learning_attempts")
public class LearningAttemptEntity {

    @Id
    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Column(name = "session_id")
    private UUID sessionId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "class_id", nullable = false)
    private UUID classId;

    @Enumerated(EnumType.STRING)
    @Column(name = "context_type", nullable = false, length = 32)
    private AttemptContextType contextType;

    @Column(name = "context_ref", nullable = false, length = 96)
    private String contextRef;

    @Column(name = "context_id", nullable = false)
    private UUID contextId;

    @Column(name = "lab_id", nullable = false)
    private UUID labId;

    @Column(name = "version_id")
    private UUID versionId;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private LearningAttemptState state = LearningAttemptState.ACTIVE;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.now();

    @Column(name = "effective_deadline")
    private Instant effectiveDeadline;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "graded_at")
    private Instant gradedAt;

    @Column(name = "raw_score", precision = 10, scale = 2)
    private BigDecimal rawScore;

    @Column(name = "max_score", precision = 10, scale = 2)
    private BigDecimal maxScore;

    @Column(name = "late_days", nullable = false)
    private int lateDays = 0;

    @Column(name = "final_score", precision = 10, scale = 2)
    private BigDecimal finalScore;

    @Column(name = "steps_passed", nullable = false)
    private int stepsPassed = 0;

    @Column(name = "steps_total", nullable = false)
    private int stepsTotal = 0;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "step_results", nullable = false, columnDefinition = "jsonb")
    private Map<String, Boolean> stepResults = new LinkedHashMap<>();

    @Column(name = "last_step_checked_at")
    private Instant lastStepCheckedAt;

    @Column(name = "auto_compensated_seconds", nullable = false)
    private int autoCompensatedSeconds = 0;

    @Column(name = "extra_time_minutes", nullable = false)
    private int extraTimeMinutes = 0;

    @Column(name = "lost_at")
    private Instant lostAt;

    @Column(name = "cpu_alert_at")
    private Instant cpuAlertAt;

    @Column(name = "cpu_ratio", precision = 6, scale = 4)
    private BigDecimal cpuRatio;

    @Column(name = "recording_available", nullable = false)
    private boolean recordingAvailable = false;

    @Column(name = "idempotency_key")
    private UUID idempotencyKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "variant_values", nullable = false, columnDefinition = "jsonb")
    private Map<String, String> variantValues = new LinkedHashMap<>();

    public LearningAttemptEntity() {
    }

    public LearningAttemptEntity(UUID attemptId,
                                 UUID sessionId,
                                 UUID userId,
                                 UUID classId,
                                 AttemptContextType contextType,
                                 String contextRef,
                                 UUID contextId,
                                 UUID labId,
                                 UUID versionId,
                                 int attemptNumber) {
        this.attemptId = attemptId;
        this.sessionId = sessionId;
        this.userId = userId;
        this.classId = classId;
        this.contextType = contextType;
        this.contextRef = contextRef;
        this.contextId = contextId;
        this.labId = labId;
        this.versionId = versionId;
        this.attemptNumber = attemptNumber;
        this.state = LearningAttemptState.ACTIVE;
        this.startedAt = Instant.now();
    }

    public UUID getAttemptId() {
        return attemptId;
    }

    public void setAttemptId(UUID attemptId) {
        this.attemptId = attemptId;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public void setSessionId(UUID sessionId) {
        this.sessionId = sessionId;
    }

    public UUID getUserId() {
        return userId;
    }

    public void setUserId(UUID userId) {
        this.userId = userId;
    }

    public UUID getClassId() {
        return classId;
    }

    public void setClassId(UUID classId) {
        this.classId = classId;
    }

    public AttemptContextType getContextType() {
        return contextType;
    }

    public void setContextType(AttemptContextType contextType) {
        this.contextType = contextType;
    }

    public String getContextRef() {
        return contextRef;
    }

    public void setContextRef(String contextRef) {
        this.contextRef = contextRef;
    }

    public UUID getContextId() {
        return contextId;
    }

    public void setContextId(UUID contextId) {
        this.contextId = contextId;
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

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public void setAttemptNumber(int attemptNumber) {
        this.attemptNumber = attemptNumber;
    }

    public LearningAttemptState getState() {
        return state;
    }

    public void setState(LearningAttemptState state) {
        this.state = state;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getEffectiveDeadline() {
        return effectiveDeadline;
    }

    public void setEffectiveDeadline(Instant effectiveDeadline) {
        this.effectiveDeadline = effectiveDeadline;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public void setSubmittedAt(Instant submittedAt) {
        this.submittedAt = submittedAt;
    }

    public Instant getGradedAt() {
        return gradedAt;
    }

    public void setGradedAt(Instant gradedAt) {
        this.gradedAt = gradedAt;
    }

    public BigDecimal getRawScore() {
        return rawScore;
    }

    public void setRawScore(BigDecimal rawScore) {
        this.rawScore = rawScore;
    }

    public BigDecimal getMaxScore() {
        return maxScore;
    }

    public void setMaxScore(BigDecimal maxScore) {
        this.maxScore = maxScore;
    }

    public int getLateDays() {
        return lateDays;
    }

    public void setLateDays(int lateDays) {
        this.lateDays = lateDays;
    }

    public BigDecimal getFinalScore() {
        return finalScore;
    }

    public void setFinalScore(BigDecimal finalScore) {
        this.finalScore = finalScore;
    }

    public int getStepsPassed() {
        return stepsPassed;
    }

    public void setStepsPassed(int stepsPassed) {
        this.stepsPassed = stepsPassed;
    }

    public int getStepsTotal() {
        return stepsTotal;
    }

    public void setStepsTotal(int stepsTotal) {
        this.stepsTotal = stepsTotal;
    }

    public Map<String, Boolean> getStepResults() {
        return stepResults;
    }

    public void setStepResults(Map<String, Boolean> stepResults) {
        this.stepResults = stepResults != null ? new LinkedHashMap<>(stepResults) : new LinkedHashMap<>();
    }

    public Instant getLastStepCheckedAt() {
        return lastStepCheckedAt;
    }

    public void setLastStepCheckedAt(Instant lastStepCheckedAt) {
        this.lastStepCheckedAt = lastStepCheckedAt;
    }

    public int getAutoCompensatedSeconds() {
        return autoCompensatedSeconds;
    }

    public void setAutoCompensatedSeconds(int autoCompensatedSeconds) {
        this.autoCompensatedSeconds = autoCompensatedSeconds;
    }

    public int getExtraTimeMinutes() {
        return extraTimeMinutes;
    }

    public void setExtraTimeMinutes(int extraTimeMinutes) {
        this.extraTimeMinutes = extraTimeMinutes;
    }

    public Instant getLostAt() {
        return lostAt;
    }

    public void setLostAt(Instant lostAt) {
        this.lostAt = lostAt;
    }

    public Instant getCpuAlertAt() {
        return cpuAlertAt;
    }

    public void setCpuAlertAt(Instant cpuAlertAt) {
        this.cpuAlertAt = cpuAlertAt;
    }

    public BigDecimal getCpuRatio() {
        return cpuRatio;
    }

    public void setCpuRatio(BigDecimal cpuRatio) {
        this.cpuRatio = cpuRatio;
    }

    public boolean isRecordingAvailable() {
        return recordingAvailable;
    }

    public void setRecordingAvailable(boolean recordingAvailable) {
        this.recordingAvailable = recordingAvailable;
    }

    public UUID getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(UUID idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public Map<String, String> getVariantValues() {
        return variantValues;
    }

    public void setVariantValues(Map<String, String> variantValues) {
        this.variantValues = variantValues != null ? new LinkedHashMap<>(variantValues) : new LinkedHashMap<>();
    }
}
