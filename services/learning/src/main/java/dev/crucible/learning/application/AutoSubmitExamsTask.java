package dev.crucible.learning.application;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.persistence.ExamRepository;
import dev.crucible.learning.infrastructure.persistence.ExamTimeAdjustmentRepository;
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
 * Tác vụ định kỳ tự động nộp lượt thi khi chạm {@code effective_deadline}, hết hiệu lực đề xuất cộng giờ PENDING,
 * chuyển kỳ thi sang {@code ENDED} khi toàn bộ lượt thi đã nộp VÀ {@code now >= end_time}, đồng thời phát
 * sự kiện {@code learning.exam.closed} qua outbox (BR-M3.09, AC-L2.3, AC-L2.7, CR-MOD-M3 mục 4.1 & 8).
 */
@Component
public class AutoSubmitExamsTask {

    private static final Logger log = LoggerFactory.getLogger(AutoSubmitExamsTask.class);
    private static final List<LearningAttemptState> OPEN_STATES = List.of(
            LearningAttemptState.ACTIVE, LearningAttemptState.LOST
    );

    private final LearningAttemptRepository learningAttemptRepository;
    private final ExamRepository examRepository;
    private final ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    private final ExamSchedulingService examSchedulingService;
    private final AttemptsApi attemptsApi;
    private final TransactionTemplate transactionTemplate;

    public AutoSubmitExamsTask(LearningAttemptRepository learningAttemptRepository,
                               ExamRepository examRepository,
                               ExamTimeAdjustmentRepository examTimeAdjustmentRepository,
                               ExamSchedulingService examSchedulingService,
                               AttemptsApi attemptsApi,
                               TransactionTemplate transactionTemplate) {
        this.learningAttemptRepository = learningAttemptRepository;
        this.examRepository = examRepository;
        this.examTimeAdjustmentRepository = examTimeAdjustmentRepository;
        this.examSchedulingService = examSchedulingService;
        this.attemptsApi = attemptsApi;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(
            fixedDelayString = "${crucible.exams.auto-submit-interval:15s}",
            initialDelayString = "${crucible.exams.auto-submit-interval:15s}"
    )
    @SchedulerLock(name = "learning_auto_submit_exams", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    public void runScheduled() {
        processOverdueExamAttemptsAndCloseExams();
    }

    public int processOverdueExamAttemptsAndCloseExams() {
        Instant now = Instant.now();
        List<LearningAttemptEntity> overdue = learningAttemptRepository.findOverdueAttempts(
                AttemptContextType.EXAM, OPEN_STATES, now
        );

        int submittedCount = 0;
        for (LearningAttemptEntity attempt : overdue) {
            if (submitSingleOverdueAttempt(attempt, now)) {
                submittedCount++;
            }
        }

        closeCompletedExams(now);
        return submittedCount;
    }

    private boolean submitSingleOverdueAttempt(LearningAttemptEntity attempt, Instant now) {
        try {
            attemptsApi.submitAttempt(attempt.getAttemptId());
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code != 404 && code != 409) {
                log.warn("Auto-submit exam attempt {} failed with status {}: {}",
                        attempt.getAttemptId(), code, ex.getMessage());
                return false;
            }
        } catch (RestClientException ex) {
            log.warn("Could not reach content-service to auto-submit exam attempt {}: {}",
                    attempt.getAttemptId(), ex.getMessage());
            return false;
        }

        transactionTemplate.executeWithoutResult(status -> {
            examTimeAdjustmentRepository.expirePendingByExamIdAndUserId(
                    attempt.getContextId(), attempt.getUserId(), now
            );
            learningAttemptRepository.findById(attempt.getAttemptId()).ifPresent(found -> {
                if (found.getState() == LearningAttemptState.ACTIVE || found.getState() == LearningAttemptState.LOST) {
                    found.setState(LearningAttemptState.SUBMITTED);
                    found.setSubmittedAt(now);
                    found.setLostAt(null);
                    learningAttemptRepository.save(found);
                }
            });
        });
        return true;
    }

    private void closeCompletedExams(Instant now) {
        List<ExamEntity> candidates = examRepository.findByStatusAndEndTimeLessThanEqual(ExamStatus.IN_PROGRESS, now);
        for (ExamEntity exam : candidates) {
            boolean hasOpenAttempts = learningAttemptRepository.existsByContextTypeAndContextIdAndStateIn(
                    AttemptContextType.EXAM, exam.getId(), OPEN_STATES
            );
            if (hasOpenAttempts) {
                continue;
            }
            transactionTemplate.executeWithoutResult(status -> examRepository.findById(exam.getId()).ifPresent(found -> {
                if (found.getStatus() == ExamStatus.IN_PROGRESS) {
                    found.setStatus(ExamStatus.ENDED);
                    found.setUpdatedAt(now);
                    examRepository.save(found);
                    examSchedulingService.publishExamClosedEvent(found, now);
                }
            }));
        }
    }
}
