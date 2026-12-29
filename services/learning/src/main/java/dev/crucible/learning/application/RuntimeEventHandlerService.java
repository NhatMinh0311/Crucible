package dev.crucible.learning.application;

import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.infrastructure.persistence.LearningAttemptRepository;
import dev.crucible.platform.events.EventEnvelope;
import dev.crucible.platform.events.InboxGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Xử lý các sự kiện nhận từ M1 (runtime-api) trên exchange {@code crucible.events}:
 * - {@code runtime.session.lost} (BR-M3.10, AC-L2.4)
 * - {@code runtime.session.terminated} (BR-M3.16, AC-L2.11)
 */
@Service
public class RuntimeEventHandlerService {

    private static final Logger log = LoggerFactory.getLogger(RuntimeEventHandlerService.class);

    private final InboxGuard inboxGuard;
    private final LearningAttemptRepository learningAttemptRepository;
    private final CheatingDetectionService cheatingDetectionService;

    public RuntimeEventHandlerService(InboxGuard inboxGuard,
                                      LearningAttemptRepository learningAttemptRepository) {
        this(inboxGuard, learningAttemptRepository, null);
    }

    @Autowired
    public RuntimeEventHandlerService(InboxGuard inboxGuard,
                                      LearningAttemptRepository learningAttemptRepository,
                                      CheatingDetectionService cheatingDetectionService) {
        this.inboxGuard = inboxGuard;
        this.learningAttemptRepository = learningAttemptRepository;
        this.cheatingDetectionService = cheatingDetectionService;
    }

    @Transactional
    public boolean handleEvent(EventEnvelope<Map<String, Object>> event) {
        if (event == null || event.id() == null || event.type() == null) {
            return false;
        }
        if (!inboxGuard.accept(event)) {
            log.debug("Ignored duplicate or older runtime event id={} type={} seq={}",
                    event.id(), event.type(), event.sequence());
            return false;
        }
        Map<String, Object> data = event.data();
        if (data == null) {
            return false;
        }
        Instant fallbackTime = event.time() != null ? event.time().toInstant() : Instant.now();

        return switch (event.type()) {
            case "runtime.session.lost" -> handleSessionLost(data, fallbackTime);
            case "runtime.session.terminated" -> handleSessionTerminated(data);
            case "runtime.session.resource-alert" -> handleResourceAlert(data, fallbackTime);
            case "runtime.recording.available" -> handleRecordingAvailable(data);
            case "runtime.terminal.connected" -> handleTerminalConnected(data, fallbackTime);
            case "runtime.terminal.input-line" -> handleTerminalInputLine(data, fallbackTime);
            default -> false;
        };
    }

    private boolean handleSessionLost(Map<String, Object> data, Instant fallbackTime) {
        Optional<LearningAttemptEntity> attemptOpt = findAttempt(data);
        if (attemptOpt.isEmpty()) {
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        if (attempt.getContextType() != AttemptContextType.EXAM) {
            return false;
        }
        if (attempt.getState() == LearningAttemptState.SUBMITTED
                || attempt.getState() == LearningAttemptState.GRADED) {
            return false;
        }

        Instant lostAt = parseInstant(data.get("lostAt"), fallbackTime);
        attempt.setState(LearningAttemptState.LOST);
        if (attempt.getLostAt() == null) {
            attempt.setLostAt(lostAt);
        }
        learningAttemptRepository.save(attempt);
        return true;
    }

    /**
     * BR-M3.16, AC-L2.11: Phiên thi kết thúc do OUT_OF_MEMORY hoặc ENVIRONMENT_FAILED khi chưa nộp:
     * giữ nguyên quyền tiếp tục (resume bằng phiên mới trên M2), KHÔNG ghi lost_at và KHÔNG bù giờ tự động.
     */
    private boolean handleSessionTerminated(Map<String, Object> data) {
        Optional<LearningAttemptEntity> attemptOpt = findAttempt(data);
        if (attemptOpt.isEmpty()) {
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        if (attempt.getContextType() != AttemptContextType.EXAM) {
            return false;
        }
        if (attempt.getState() == LearningAttemptState.SUBMITTED
                || attempt.getState() == LearningAttemptState.GRADED) {
            return false;
        }

        String endReason = data.get("endReason") instanceof String s ? s.trim() : "";
        if ("OUT_OF_MEMORY".equals(endReason) || "ENVIRONMENT_FAILED".equals(endReason)) {
            attempt.setLostAt(null);
            attempt.setState(LearningAttemptState.ACTIVE);
            learningAttemptRepository.save(attempt);
            log.info("Recorded abnormal session termination ({}) for exam attempt {} without auto-compensation",
                    endReason, attempt.getAttemptId());
            return true;
        }
        return false;
    }

    /**
     * BR-M3.15, AC-L2.10: Khi nhận {@code runtime.session.resource-alert} với {@code priority = EXAM}
     * và {@code action = REPORTED}, cập nhật {@code cpu_alert_at} và {@code cpu_ratio} trên {@code learning_attempts}
     * để hiển thị cảnh báo trên SCR-27; không tạo tín hiệu gian lận và không ảnh hưởng điểm.
     */
    private boolean handleResourceAlert(Map<String, Object> data, Instant fallbackTime) {
        String priority = data.get("priority") instanceof String s ? s.trim() : "";
        String action = data.get("action") instanceof String s ? s.trim() : "";
        if (!"EXAM".equals(priority) || !"REPORTED".equals(action)) {
            return false;
        }
        Optional<LearningAttemptEntity> attemptOpt = findAttempt(data);
        if (attemptOpt.isEmpty()) {
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        if (attempt.getContextType() != AttemptContextType.EXAM) {
            return false;
        }
        Instant detectedAt = parseInstant(data.get("detectedAt"), fallbackTime);
        BigDecimal cpuRatio = toBigDecimal(data.get("cpuRatio"));
        attempt.setCpuAlertAt(detectedAt);
        if (cpuRatio != null) {
            attempt.setCpuRatio(cpuRatio.setScale(4, RoundingMode.HALF_UP));
        }
        learningAttemptRepository.save(attempt);
        log.info("Recorded CPU resource alert for exam attempt={} cpuRatio={}", attempt.getAttemptId(), attempt.getCpuRatio());
        return true;
    }

    /**
     * L08: Đánh dấu bản ghi asciicast đã sẵn sàng sau khi phiên kết thúc ({@code runtime.recording.available}).
     */
    private boolean handleRecordingAvailable(Map<String, Object> data) {
        Optional<LearningAttemptEntity> attemptOpt = findAttempt(data);
        if (attemptOpt.isEmpty()) {
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        attempt.setRecordingAvailable(true);
        learningAttemptRepository.save(attempt);
        return true;
    }

    private boolean handleTerminalConnected(Map<String, Object> data, Instant fallbackTime) {
        if (cheatingDetectionService == null) {
            return false;
        }
        Optional<LearningAttemptEntity> attemptOpt = findAttempt(data);
        if (attemptOpt.isEmpty()) {
            return false;
        }
        String mode = data.get("mode") instanceof String s ? s : "";
        String clientIp = data.get("clientIp") instanceof String s ? s : "";
        Instant connectedAt = parseInstant(data.get("connectedAt"), fallbackTime);
        return cheatingDetectionService.onTerminalConnected(attemptOpt.get(), mode, clientIp, connectedAt);
    }

    private boolean handleTerminalInputLine(Map<String, Object> data, Instant fallbackTime) {
        if (cheatingDetectionService == null) {
            return false;
        }
        Optional<LearningAttemptEntity> attemptOpt = findAttempt(data);
        if (attemptOpt.isEmpty()) {
            return false;
        }
        String line = data.get("line") instanceof String s ? s : "";
        boolean pasted = Boolean.TRUE.equals(data.get("pasted"));
        Instant enteredAt = parseInstant(data.get("enteredAt"), fallbackTime);
        return cheatingDetectionService.onTerminalInputLine(attemptOpt.get(), line, pasted, enteredAt);
    }

    private static BigDecimal toBigDecimal(Object val) {
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) {
            try {
                return new BigDecimal(n.toString());
            } catch (NumberFormatException ignored) {
                return BigDecimal.valueOf(n.doubleValue());
            }
        }
        if (val instanceof String s && !s.isBlank()) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private Optional<LearningAttemptEntity> findAttempt(Map<String, Object> data) {
        Object labelsObj = data.get("labels");
        if (labelsObj instanceof Map<?, ?> labels) {
            UUID attemptId = toUuid(labels.get("attemptId"));
            if (attemptId != null) {
                Optional<LearningAttemptEntity> byId = learningAttemptRepository.findById(attemptId);
                if (byId.isPresent()) {
                    return byId;
                }
            }
        }
        UUID sessionId = toUuid(data.get("sessionId"));
        if (sessionId != null) {
            return learningAttemptRepository.findBySessionId(sessionId);
        }
        return Optional.empty();
    }

    private static UUID toUuid(Object val) {
        if (val instanceof UUID u) return u;
        if (val instanceof String s && !s.isBlank()) {
            try {
                return UUID.fromString(s.trim());
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Instant parseInstant(Object val, Instant fallback) {
        if (val instanceof Instant i) return i;
        if (val instanceof OffsetDateTime odt) return odt.toInstant();
        if (val instanceof String s && !s.isBlank()) {
            try {
                return OffsetDateTime.parse(s.trim()).toInstant();
            } catch (Exception ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
