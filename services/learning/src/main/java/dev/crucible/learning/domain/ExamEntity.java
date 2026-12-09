package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "exams")
public class ExamEntity {

    @Id
    @Column(nullable = false)
    private UUID id;

    @Column(name = "class_id", nullable = false)
    private UUID classId;

    @Column(name = "lab_id", nullable = false)
    private UUID labId;

    @Column(name = "version_id", nullable = false)
    private UUID versionId;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "start_time", nullable = false)
    private Instant startTime;

    @Column(name = "end_time", nullable = false)
    private Instant endTime;

    @Column(name = "entry_deadline", nullable = false)
    private Instant entryDeadline;

    @Enumerated(EnumType.STRING)
    @Column(name = "feedback_mode", nullable = false, length = 32)
    private ExamFeedbackMode feedbackMode = ExamFeedbackMode.RECORDED_ONLY;

    @Column(name = "hints_enabled", nullable = false)
    private boolean hintsEnabled = false;

    @Column(name = "reservation_id")
    private UUID reservationId;

    @Column(name = "reservation_ref", nullable = false, unique = true, length = 96)
    private String reservationRef;

    @Column(name = "reserved_slots", nullable = false)
    private int reservedSlots = 0;

    @Column(name = "shortfall_slots", nullable = false)
    private int shortfallSlots = 0;

    @Column(name = "shortfall_reason", length = 64)
    private String shortfallReason;

    @Column(name = "max_duration_minutes", nullable = false)
    private int maxDurationMinutes = 180;

    @Column(name = "auto_compensation_max_minutes", nullable = false)
    private int autoCompensationMaxMinutes = 15;

    @Column(name = "extra_time_max_minutes", nullable = false)
    private int extraTimeMaxMinutes = 30;

    @Column(name = "waiting_room_minutes", nullable = false)
    private int waitingRoomMinutes = 15;

    @Column(name = "regrade_window_days", nullable = false)
    private int regradeWindowDays = 7;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ExamStatus status = ExamStatus.SCHEDULED;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public ExamEntity() {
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

    public Instant getStartTime() {
        return startTime;
    }

    public void setStartTime(Instant startTime) {
        this.startTime = startTime;
    }

    public Instant getEndTime() {
        return endTime;
    }

    public void setEndTime(Instant endTime) {
        this.endTime = endTime;
    }

    public Instant getEntryDeadline() {
        return entryDeadline;
    }

    public void setEntryDeadline(Instant entryDeadline) {
        this.entryDeadline = entryDeadline;
    }

    public ExamFeedbackMode getFeedbackMode() {
        return feedbackMode;
    }

    public void setFeedbackMode(ExamFeedbackMode feedbackMode) {
        this.feedbackMode = feedbackMode;
    }

    public boolean isHintsEnabled() {
        return hintsEnabled;
    }

    public void setHintsEnabled(boolean hintsEnabled) {
        this.hintsEnabled = hintsEnabled;
    }

    public UUID getReservationId() {
        return reservationId;
    }

    public void setReservationId(UUID reservationId) {
        this.reservationId = reservationId;
    }

    public String getReservationRef() {
        return reservationRef;
    }

    public void setReservationRef(String reservationRef) {
        this.reservationRef = reservationRef;
    }

    public int getReservedSlots() {
        return reservedSlots;
    }

    public void setReservedSlots(int reservedSlots) {
        this.reservedSlots = reservedSlots;
    }

    public int getShortfallSlots() {
        return shortfallSlots;
    }

    public void setShortfallSlots(int shortfallSlots) {
        this.shortfallSlots = shortfallSlots;
    }

    public String getShortfallReason() {
        return shortfallReason;
    }

    public void setShortfallReason(String shortfallReason) {
        this.shortfallReason = shortfallReason;
    }

    public int getMaxDurationMinutes() {
        return maxDurationMinutes;
    }

    public void setMaxDurationMinutes(int maxDurationMinutes) {
        this.maxDurationMinutes = maxDurationMinutes;
    }

    public int getAutoCompensationMaxMinutes() {
        return autoCompensationMaxMinutes;
    }

    public void setAutoCompensationMaxMinutes(int autoCompensationMaxMinutes) {
        this.autoCompensationMaxMinutes = autoCompensationMaxMinutes;
    }

    public int getExtraTimeMaxMinutes() {
        return extraTimeMaxMinutes;
    }

    public void setExtraTimeMaxMinutes(int extraTimeMaxMinutes) {
        this.extraTimeMaxMinutes = extraTimeMaxMinutes;
    }

    public int getWaitingRoomMinutes() {
        return waitingRoomMinutes;
    }

    public void setWaitingRoomMinutes(int waitingRoomMinutes) {
        this.waitingRoomMinutes = waitingRoomMinutes;
    }

    public int getRegradeWindowDays() {
        return regradeWindowDays;
    }

    public void setRegradeWindowDays(int regradeWindowDays) {
        this.regradeWindowDays = regradeWindowDays;
    }

    public ExamStatus getStatus() {
        return status;
    }

    public void setStatus(ExamStatus status) {
        this.status = status;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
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
