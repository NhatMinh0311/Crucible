package dev.crucible.learning.application;

import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.persistence.LearningAttemptRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.util.List;

/**
 * Tác vụ định kỳ tự động nộp các lượt làm bài tập đã chạm hạn cuối cùng cho phép
 * (AC-L1.2, BR-M3.02, CR-MOD-M3 mục 8).
 */
@Component
public class AutoSubmitAssignmentsTask {

    private static final Logger log = LoggerFactory.getLogger(AutoSubmitAssignmentsTask.class);
    private static final List<LearningAttemptState> OPEN_STATES = List.of(
            LearningAttemptState.ACTIVE,
            LearningAttemptState.LOST
    );

    private final LearningAttemptRepository learningAttemptRepository;
    private final AttemptsApi attemptsApi;
    private final TransactionTemplate transactionTemplate;

    public AutoSubmitAssignmentsTask(LearningAttemptRepository learningAttemptRepository,
                                     AttemptsApi attemptsApi,
                                     TransactionTemplate transactionTemplate) {
        this.learningAttemptRepository = learningAttemptRepository;
        this.attemptsApi = attemptsApi;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(fixedDelayString = "${crucible.assignments.auto-submit-interval:1m}")
    @SchedulerLock(name = "learning_auto_submit_assignments", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void runScheduled() {
        processOverdueAssignments();
    }

    public int processOverdueAssignments() {
        Instant now = Instant.now();
        List<LearningAttemptEntity> overdue = learningAttemptRepository.findOverdueAttempts(
                AttemptContextType.ASSIGNMENT, OPEN_STATES, now
        );
        int submittedCount = 0;
        for (LearningAttemptEntity attempt : overdue) {
            if (submitOverdueAttempt(attempt, now)) {
                submittedCount++;
            }
        }
        return submittedCount;
    }

    private boolean submitOverdueAttempt(LearningAttemptEntity attempt, Instant now) {
        try {
            attemptsApi.submitAttempt(attempt.getAttemptId());
            markAttemptSubmitted(attempt.getAttemptId(), now);
            return true;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 409) {
                log.info("Overdue assignment attempt {} already closed/submitted on M2 (409); marking SUBMITTED",
                        attempt.getAttemptId());
                markAttemptSubmitted(attempt.getAttemptId(), now);
                return true;
            }
            log.warn("Failed to auto-submit overdue assignment attempt {} (HTTP {})",
                    attempt.getAttemptId(), ex.getStatusCode().value());
            return false;
        } catch (RestClientException ex) {
            log.warn("Could not reach content-service to auto-submit assignment attempt {}: {}",
                    attempt.getAttemptId(), ex.getMessage());
            return false;
        }
    }

    private void markAttemptSubmitted(java.util.UUID attemptId, Instant now) {
        transactionTemplate.executeWithoutResult(status -> learningAttemptRepository.findById(attemptId).ifPresent(a -> {
            if (a.getState() == LearningAttemptState.ACTIVE || a.getState() == LearningAttemptState.LOST) {
                a.setState(LearningAttemptState.SUBMITTED);
                if (a.getSubmittedAt() == null) {
                    // Bài làm dừng tại effective_deadline; không dùng now để độ trễ chu kỳ quét không cộng dư 1 ngày phạt (BR-M3.02, BR-M3.04).
                    a.setSubmittedAt(a.getEffectiveDeadline() != null ? a.getEffectiveDeadline() : now);
                }
                learningAttemptRepository.save(a);
            }
        }));
    }
}
