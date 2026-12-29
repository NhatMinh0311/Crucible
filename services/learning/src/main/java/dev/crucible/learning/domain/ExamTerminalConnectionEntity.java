package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "exam_terminal_connections")
public class ExamTerminalConnectionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(name = "attempt_id", nullable = false)
    private UUID attemptId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "client_ip", nullable = false, length = 128)
    private String clientIp;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt = Instant.now();

    public ExamTerminalConnectionEntity() {
    }

    public ExamTerminalConnectionEntity(UUID examId, UUID attemptId, UUID userId, String clientIp, Instant connectedAt) {
        this.examId = examId;
        this.attemptId = attemptId;
        this.userId = userId;
        this.clientIp = clientIp;
        this.connectedAt = connectedAt != null ? connectedAt : Instant.now();
    }

    public Long getId() { return id; }
    public UUID getExamId() { return examId; }
    public UUID getAttemptId() { return attemptId; }
    public UUID getUserId() { return userId; }
    public String getClientIp() { return clientIp; }
    public Instant getConnectedAt() { return connectedAt; }
}
