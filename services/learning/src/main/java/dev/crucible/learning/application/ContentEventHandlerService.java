package dev.crucible.learning.application;

import dev.crucible.learning.domain.AssignmentEntity;
import dev.crucible.learning.domain.AssignmentExtensionEntity;
import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.ExamEntity;
import dev.crucible.learning.domain.ExamTimeAdjustmentEntity;
import dev.crucible.learning.domain.ExamTimeAdjustmentStatus;
import dev.crucible.learning.domain.ExamTimeAdjustmentType;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.domain.PublishedLabEntity;
import dev.crucible.learning.infrastructure.persistence.AssignmentExtensionRepository;
import dev.crucible.learning.infrastructure.persistence.AssignmentRepository;
import dev.crucible.learning.infrastructure.persistence.ExamRepository;
import dev.crucible.learning.infrastructure.persistence.ExamTimeAdjustmentRepository;
import dev.crucible.learning.infrastructure.persistence.LearningAttemptRepository;
import dev.crucible.learning.infrastructure.persistence.PublishedLabRepository;
import dev.crucible.platform.events.EventEnvelope;
import dev.crucible.platform.events.InboxGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Xử lý các sự kiện nhận từ M2 (content-service):
 * - content.lab.published
 * - content.attempt.step-checked
 * - content.attempt.resumed
 * - content.attempt.graded
 */
@Service
public class ContentEventHandlerService {

    private static final Logger log = LoggerFactory.getLogger(ContentEventHandlerService.class);

    private final InboxGuard inboxGuard;
    private final PublishedLabRepository publishedLabRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final AssignmentRepository assignmentRepository;
    private final AssignmentExtensionRepository assignmentExtensionRepository;
    private final ExamRepository examRepository;
    private final ExamTimeAdjustmentRepository examTimeAdjustmentRepository;

    public ContentEventHandlerService(InboxGuard inboxGuard,
                                      PublishedLabRepository publishedLabRepository,
                                      LearningAttemptRepository learningAttemptRepository,
                                      AssignmentRepository assignmentRepository,
                                      AssignmentExtensionRepository assignmentExtensionRepository) {
        this(inboxGuard, publishedLabRepository, learningAttemptRepository,
                assignmentRepository, assignmentExtensionRepository, null, null);
    }

    @Autowired
    public ContentEventHandlerService(InboxGuard inboxGuard,
                                      PublishedLabRepository publishedLabRepository,
                                      LearningAttemptRepository learningAttemptRepository,
                                      AssignmentRepository assignmentRepository,
                                      AssignmentExtensionRepository assignmentExtensionRepository,
                                      ExamRepository examRepository,
                                      ExamTimeAdjustmentRepository examTimeAdjustmentRepository) {
        this.inboxGuard = inboxGuard;
        this.publishedLabRepository = publishedLabRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.assignmentRepository = assignmentRepository;
        this.assignmentExtensionRepository = assignmentExtensionRepository;
        this.examRepository = examRepository;
        this.examTimeAdjustmentRepository = examTimeAdjustmentRepository;
    }

    @Transactional
    public boolean handleEvent(EventEnvelope<Map<String, Object>> event) {
        if (event == null || event.id() == null || event.type() == null) {
            return false;
        }
        if (!inboxGuard.accept(event)) {
            log.debug("Ignored duplicate or older event id={} type={} seq={}", event.id(), event.type(), event.sequence());
            return false;
        }
        Map<String, Object> data = event.data();
        if (data == null) {
            return false;
        }
        Instant eventTime = event.time() != null ? event.time().toInstant() : Instant.now();

        return switch (event.type()) {
            case "content.lab.published" -> handleLabPublished(data, eventTime);
            case "content.attempt.step-checked" -> handleAttemptStepChecked(data, eventTime);
            case "content.attempt.resumed" -> handleAttemptResumed(data, eventTime);
            case "content.attempt.graded" -> handleAttemptGraded(data, eventTime);
            default -> false;
        };
    }

    private boolean handleLabPublished(Map<String, Object> data, Instant publishedAt) {
        UUID labId = toUuid(data.get("labId"));
        UUID versionId = toUuid(data.get("versionId"));
        if (labId == null || versionId == null) {
            return false;
        }
        int version = toInt(data.get("version"), 1);
        String slug = toString(data.get("slug"), "lab-" + labId);
        String title = toString(data.get("title"), slug);
        BigDecimal maxScore = toBigDecimal(data.get("maxScore"), BigDecimal.valueOf(100));
        int stepCount = toInt(data.get("stepCount"), 1);
        String image = toString(data.get("image"), "ubuntu-nginx");
        String profile = toString(data.get("profile"), "small");

        PublishedLabEntity entity = publishedLabRepository.findById(versionId).orElseGet(PublishedLabEntity::new);
        entity.setVersionId(versionId);
        entity.setLabId(labId);
        entity.setVersion(version);
        entity.setSlug(slug);
        entity.setTitle(title);
        entity.setMaxScore(maxScore);
        entity.setStepCount(stepCount);
        entity.setImage(image);
        entity.setProfile(profile);
        entity.setPublishedAt(publishedAt);

        publishedLabRepository.save(entity);
        return true;
    }

    private boolean handleAttemptStepChecked(Map<String, Object> data, Instant checkedAt) {
        UUID attemptId = toUuid(data.get("attemptId"));
        if (attemptId == null) {
            return false;
        }
        var attemptOpt = learningAttemptRepository.findById(attemptId);
        if (attemptOpt.isEmpty()) {
            log.warn("Received content.attempt.step-checked event for unknown attemptId={}; event was accepted by inbox and skipped", attemptId);
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        if (attempt.getState() == LearningAttemptState.GRADED) {
            return false;
        }
        BigDecimal score = toBigDecimal(data.get("score"), attempt.getRawScore());
        String stepId = toString(data.get("stepId"), null);
        Boolean passed = data.get("passed") instanceof Boolean b ? b : null;
        attempt.setRawScore(score);
        if (stepId != null && passed != null) {
            Map<String, Boolean> stepResults = new java.util.LinkedHashMap<>(attempt.getStepResults());
            stepResults.put(stepId, passed);
            attempt.setStepResults(stepResults);
            int passedCount = (int) stepResults.values().stream().filter(Boolean.TRUE::equals).count();
            if (attempt.getStepsTotal() > 0) {
                passedCount = Math.min(attempt.getStepsTotal(), passedCount);
            }
            attempt.setStepsPassed(passedCount);
        }
        attempt.setLastStepCheckedAt(checkedAt);
        learningAttemptRepository.save(attempt);
        return true;
    }

    private boolean handleAttemptResumed(Map<String, Object> data, Instant resumedEventTime) {
        UUID attemptId = toUuid(data.get("attemptId"));
        UUID sessionId = toUuid(data.get("sessionId"));
        if (attemptId == null || sessionId == null) {
            return false;
        }
        var attemptOpt = learningAttemptRepository.findById(attemptId);
        if (attemptOpt.isEmpty()) {
            log.warn("Received content.attempt.resumed event for unknown attemptId={}; event was accepted by inbox and skipped", attemptId);
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        attempt.setSessionId(sessionId);
        if (attempt.getContextType() == AttemptContextType.EXAM
                && attempt.getLostAt() != null
                && examRepository != null
                && examTimeAdjustmentRepository != null) {
            ExamEntity exam = examRepository.findById(attempt.getContextId()).orElse(null);
            if (exam != null) {
                int grantedSeconds = ExamPolicy.computeAutoCompensationSeconds(
                        attempt.getLostAt(),
                        resumedEventTime,
                        attempt.getAutoCompensatedSeconds(),
                        exam.getAutoCompensationMaxMinutes()
                );
                if (grantedSeconds > 0) {
                    attempt.setAutoCompensatedSeconds(attempt.getAutoCompensatedSeconds() + grantedSeconds);
                    Instant baseDeadline = attempt.getEffectiveDeadline() != null
                            ? attempt.getEffectiveDeadline()
                            : exam.getEndTime();
                    attempt.setEffectiveDeadline(baseDeadline.plus(Duration.ofSeconds(grantedSeconds)));

                    ExamTimeAdjustmentEntity adj = new ExamTimeAdjustmentEntity();
                    adj.setExamId(exam.getId());
                    adj.setUserId(attempt.getUserId());
                    adj.setAdjustmentType(ExamTimeAdjustmentType.AUTO_COMPENSATION);
                    adj.setStatus(ExamTimeAdjustmentStatus.APPROVED);
                    adj.setMinutes(ExamPolicy.secondsToRoundedUpMinutes(grantedSeconds));
                    adj.setDurationSeconds(grantedSeconds);
                    adj.setReason("Tự động bù " + grantedSeconds + " giây do gián đoạn hạ tầng (session LOST)");
                    adj.setCreatedAt(resumedEventTime);
                    adj.setDecidedAt(resumedEventTime);
                    examTimeAdjustmentRepository.save(adj);
                }
            }
            attempt.setLostAt(null);
        }
        if (attempt.getState() == LearningAttemptState.LOST) {
            attempt.setState(LearningAttemptState.ACTIVE);
        }
        learningAttemptRepository.save(attempt);
        return true;
    }

    private boolean handleAttemptGraded(Map<String, Object> data, Instant fallbackTime) {
        UUID attemptId = toUuid(data.get("attemptId"));
        if (attemptId == null) {
            return false;
        }
        var attemptOpt = learningAttemptRepository.findById(attemptId);
        if (attemptOpt.isEmpty()) {
            log.warn("Received content.attempt.graded event for unknown attemptId={}; event was accepted by inbox and skipped", attemptId);
            return false;
        }
        LearningAttemptEntity attempt = attemptOpt.get();
        BigDecimal score = toBigDecimal(data.get("score"), BigDecimal.ZERO);
        BigDecimal maxScore = toBigDecimal(data.get("maxScore"), BigDecimal.valueOf(100));
        Instant gradedAt = parseInstant(data.get("gradedAt"), fallbackTime);

        boolean adjusted = Boolean.TRUE.equals(data.get("adjusted"));
        attempt.setRawScore(score);
        attempt.setMaxScore(maxScore);
        attempt.setGradedAt(gradedAt);
        if (attempt.getSubmittedAt() == null) {
            attempt.setSubmittedAt(gradedAt);
        }
        if (adjusted || attempt.getContextType() == AttemptContextType.PRACTICE) {
            attempt.setFinalScore(score);
        } else if (attempt.getContextType() == AttemptContextType.ASSIGNMENT) {
            applyAssignmentLatePenalty(attempt, score);
        } else if (attempt.getFinalScore() == null) {
            attempt.setFinalScore(score);
        }
        attempt.setState(LearningAttemptState.GRADED);
        learningAttemptRepository.save(attempt);
        return true;
    }

    private void applyAssignmentLatePenalty(LearningAttemptEntity attempt, BigDecimal rawScore) {
        AssignmentEntity assignment = assignmentRepository.findById(attempt.getContextId()).orElse(null);
        if (assignment == null) {
            attempt.setFinalScore(rawScore);
            return;
        }
        Instant extendedDueAt = assignmentExtensionRepository
                .findByAssignmentIdAndUserId(assignment.getId(), attempt.getUserId())
                .map(AssignmentExtensionEntity::getExtendedDueAt)
                .orElse(null);
        Instant baseDueAt = AssignmentScoringPolicy.computeBaseDueAt(assignment.getDueAt(), extendedDueAt);
        Instant effectiveSubmittedAt = attempt.getSubmittedAt() != null ? attempt.getSubmittedAt() : attempt.getGradedAt();
        // Chặn mốc nộp tại effective_deadline (không có bài làm hợp lệ nào sau effective_deadline),
        // tránh tính dư 1 ngày muộn dù content.attempt.graded đến trước hay sau tác vụ nộp tự động (BR-M3.04, AC-L1.4).
        if (effectiveSubmittedAt != null
                && attempt.getEffectiveDeadline() != null
                && effectiveSubmittedAt.isAfter(attempt.getEffectiveDeadline())) {
            effectiveSubmittedAt = attempt.getEffectiveDeadline();
            attempt.setSubmittedAt(effectiveSubmittedAt);
        }
        int lateDays = AssignmentScoringPolicy.calculateLateDays(effectiveSubmittedAt, baseDueAt);
        BigDecimal finalScore = AssignmentScoringPolicy.calculateFinalScore(
                rawScore, lateDays, assignment.getLatePenaltyPerDay()
        );
        attempt.setLateDays(lateDays);
        attempt.setFinalScore(finalScore);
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

    private static String toString(Object val, String defaultVal) {
        return (val instanceof String s && !s.isBlank()) ? s.trim() : defaultVal;
    }

    private static int toInt(Object val, int defaultVal) {
        if (val instanceof Number n) return n.intValue();
        if (val instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return defaultVal;
            }
        }
        return defaultVal;
    }

    private static BigDecimal toBigDecimal(Object val, BigDecimal defaultVal) {
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) {
            try {
                return new BigDecimal(n.toString());
            } catch (NumberFormatException ignored) {
                return BigDecimal.valueOf(n.doubleValue());
            }
        }
        if (val instanceof String s) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
                return defaultVal;
            }
        }
        return defaultVal;
    }

    private static Instant parseInstant(Object val, Instant defaultVal) {
        if (val instanceof Instant i) return i;
        if (val instanceof OffsetDateTime odt) return odt.toInstant();
        if (val instanceof String s && !s.isBlank()) {
            try {
                return OffsetDateTime.parse(s.trim()).toInstant();
            } catch (Exception ignored) {
                return defaultVal;
            }
        }
        return defaultVal;
    }
}
