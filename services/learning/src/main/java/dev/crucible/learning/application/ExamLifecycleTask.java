package dev.crucible.learning.application;

import dev.crucible.learning.domain.ExamEntity;
import dev.crucible.learning.domain.ExamStatus;
import dev.crucible.learning.infrastructure.persistence.ExamRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Tác vụ định kỳ chuyển pha kỳ thi: SCHEDULED -> WAITING_ROOM -> IN_PROGRESS (CR-MOD-M3 mục 4.1 & 8).
 */
@Component
public class ExamLifecycleTask {

    private final ExamRepository examRepository;

    public ExamLifecycleTask(ExamRepository examRepository) {
        this.examRepository = examRepository;
    }

    @Scheduled(
            fixedDelayString = "${crucible.exams.lifecycle-interval:15s}",
            initialDelayString = "${crucible.exams.lifecycle-interval:15s}"
    )
    @SchedulerLock(name = "learning_exam_lifecycle", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    @Transactional
    public void runScheduled() {
        advanceExamStates();
    }

    @Transactional
    public int advanceExamStates() {
        Instant now = Instant.now();
        List<ExamEntity> candidates = examRepository.findByStatusIn(List.of(ExamStatus.SCHEDULED, ExamStatus.WAITING_ROOM));
        int transitioned = 0;

        for (ExamEntity exam : candidates) {
            if (!now.isBefore(exam.getStartTime())) {
                if (exam.getStatus() != ExamStatus.IN_PROGRESS) {
                    exam.setStatus(ExamStatus.IN_PROGRESS);
                    exam.setUpdatedAt(now);
                    examRepository.save(exam);
                    transitioned++;
                }
            } else if (exam.getStatus() == ExamStatus.SCHEDULED) {
                Instant opensAt = ExamPolicy.computeWaitingRoomOpensAt(exam.getStartTime(), exam.getWaitingRoomMinutes());
                if (!now.isBefore(opensAt)) {
                    exam.setStatus(ExamStatus.WAITING_ROOM);
                    exam.setUpdatedAt(now);
                    examRepository.save(exam);
                    transitioned++;
                }
            }
        }
        return transitioned;
    }
}
