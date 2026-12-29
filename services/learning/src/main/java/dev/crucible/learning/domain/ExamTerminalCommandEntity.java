package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "exam_terminal_commands")
public class ExamTerminalCommandEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "normalized_line", nullable = false, columnDefinition = "text")
    private String normalizedLine;

    @Column(name = "entered_at", nullable = false)
    private Instant enteredAt = Instant.now();

    public ExamTerminalCommandEntity() {
    }

    public ExamTerminalCommandEntity(UUID examId, UUID attemptId, UUID userId, String normalizedLine, Instant enteredAt) {
        this.examId = examId;
        this.attemptId = attemptId;
        this.userId = userId;
        this.normalizedLine = normalizedLine;
        this.enteredAt = enteredAt != null ? enteredAt : Instant.now();
    }

    public Long getId() { return id; }
    public UUID getExamId() { return examId; }
    public UUID getAttemptId() { return attemptId; }
    public UUID getUserId() { return userId; }
    public String getNormalizedLine() { return normalizedLine; }
    public Instant getEnteredAt() { return enteredAt; }
}
