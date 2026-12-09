package dev.crucible.learning.application;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.persistence.AssignmentExtensionRepository;
import dev.crucible.learning.infrastructure.persistence.AssignmentRepository;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import dev.crucible.learning.infrastructure.persistence.ExamRepository;
import dev.crucible.learning.infrastructure.persistence.LearningAttemptRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Tác vụ định kỳ quét bài tập sắp đến hạn trong 24 giờ tới để phát thông báo nhắc hạn trong ứng dụng
 * không trùng lặp qua {@code dedup_key} (L15, CR-DOC-11 mục 8.2, CR-MOD-M3 mục 8).
 */
@Component
public class DeadlineReminderTask {

    private final AssignmentRepository assignmentRepository;
    private final AssignmentExtensionRepository assignmentExtensionRepository;
    private final ExamRepository examRepository;
    private final ClassRepository classRepository;
    private final ClassMemberRepository classMemberRepository;
    private final LearningAttemptRepository learningAttemptRepository;
    private final NotificationService notificationService;

    public DeadlineReminderTask(AssignmentRepository assignmentRepository,
                                AssignmentExtensionRepository assignmentExtensionRepository,
                                ExamRepository examRepository,
                                ClassRepository classRepository,
                                ClassMemberRepository classMemberRepository,
                                LearningAttemptRepository learningAttemptRepository,
                                NotificationService notificationService) {
        this.assignmentRepository = assignmentRepository;
        this.assignmentExtensionRepository = assignmentExtensionRepository;
        this.examRepository = examRepository;
        this.classRepository = classRepository;
        this.classMemberRepository = classMemberRepository;
        this.learningAttemptRepository = learningAttemptRepository;
        this.notificationService = notificationService;
    }

    @Scheduled(
            fixedDelayString = "${crucible.notifications.deadline-reminder-interval:15m}",
            initialDelayString = "${crucible.notifications.deadline-reminder-interval:15m}"
    )
    @SchedulerLock(name = "learning_deadline_reminders", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    @Transactional
    public void runScheduled() {
        dispatchUpcomingAssignmentReminders();
        dispatchUpcomingExamReminders();
    }

    @Transactional
    public int dispatchUpcomingAssignmentReminders() {
        Instant now = Instant.now();
        Instant horizon = now.plus(Duration.ofHours(24));
        List<AssignmentEntity> dueSoon = assignmentRepository.findByDueAtBetween(now, horizon);
        if (dueSoon.isEmpty()) {
            return 0;
        }

        List<UUID> assignmentIds = dueSoon.stream().map(AssignmentEntity::getId).toList();
        Map<UUID, Set<UUID>> submittedUsersByAssignment = learningAttemptRepository
                .findByContextTypeAndContextIdIn(AttemptContextType.ASSIGNMENT, assignmentIds).stream()
                .filter(a -> a.getState() == LearningAttemptState.SUBMITTED || a.getState() == LearningAttemptState.GRADED)
                .collect(Collectors.groupingBy(
                        LearningAttemptEntity::getContextId,
                        Collectors.mapping(LearningAttemptEntity::getUserId, Collectors.toSet())
                ));

        Map<UUID, Map<UUID, Instant>> extensionsByAssignment = assignmentExtensionRepository
                .findByAssignmentIdIn(assignmentIds).stream()
                .collect(Collectors.groupingBy(
                        AssignmentExtensionEntity::getAssignmentId,
                        Collectors.toMap(
                                AssignmentExtensionEntity::getUserId,
                                AssignmentExtensionEntity::getExtendedDueAt,
                                (a, b) -> a
                        )
                ));

        int dispatched = 0;
        for (AssignmentEntity assignment : dueSoon) {
            ClassEntity clazz = classRepository.findById(assignment.getClassId()).orElse(null);
            if (clazz == null) {
                continue;
            }
            Set<UUID> alreadySubmitted = submittedUsersByAssignment.getOrDefault(assignment.getId(), Set.of());
            Map<UUID, Instant> extByUser = extensionsByAssignment.getOrDefault(assignment.getId(), Map.of());
            List<ClassMemberEntity> students = classMemberRepository.findByClazzIdAndRole(clazz.getId(), ClassRole.STUDENT);

            Map<String, String> params = new LinkedHashMap<>();
            params.put("className", clazz.getName());
            params.put("assignmentTitle", assignment.getTitle());
            params.put("dueAt", NotificationTemplateRenderer.formatVietnamDateTime(assignment.getDueAt()));
            String linkPath = "/classes/" + clazz.getId();
            String dedupKey = "assignment-due-24h:" + assignment.getId();

            for (ClassMemberEntity student : students) {
                if (student.getUserId() == null || alreadySubmitted.contains(student.getUserId())) {
                    continue;
                }
                Instant effectiveDue = AssignmentScoringPolicy.computeBaseDueAt(
                        assignment.getDueAt(), extByUser.get(student.getUserId())
                );
                if (effectiveDue.isAfter(horizon)) {
                    continue;
                }
                if (notificationService.dispatch(
                        student.getUserId(),
                        student.getEmail(),
                        student.getLocale(),
                        NotificationType.ASSIGNMENT_DUE_SOON,
                        params,
                        linkPath,
                        dedupKey
                )) {
                    dispatched++;
                }
            }
        }
        return dispatched;
    }

    @Transactional
    public int dispatchUpcomingExamReminders() {
        Instant now = Instant.now();
        Instant horizon = now.plus(Duration.ofHours(24));
        List<ExamEntity> upcomingExams = examRepository.findByStatusAndStartTimeBetween(
                ExamStatus.SCHEDULED, now, horizon
        );
        if (upcomingExams.isEmpty()) {
            return 0;
        }
        int dispatched = 0;
        for (ExamEntity exam : upcomingExams) {
            ClassEntity clazz = classRepository.findById(exam.getClassId()).orElse(null);
            if (clazz == null) {
                continue;
            }
            List<ClassMemberEntity> students = classMemberRepository.findByClazzIdAndRole(clazz.getId(), ClassRole.STUDENT);
            Map<String, String> params = new LinkedHashMap<>();
            params.put("className", clazz.getName());
            params.put("examTitle", exam.getTitle());
            params.put("startTime", NotificationTemplateRenderer.formatVietnamDateTime(exam.getStartTime()));
            String linkPath = "/exams/" + exam.getId() + "/lobby";
            String dedupKey = "exam-starting-24h:" + exam.getId();

            for (ClassMemberEntity student : students) {
                if (student.getUserId() == null) {
                    continue;
                }
                if (notificationService.dispatch(
                        student.getUserId(),
                        student.getEmail(),
                        student.getLocale(),
                        NotificationType.EXAM_STARTING_SOON,
                        params,
                        linkPath,
                        dedupKey
                )) {
                    dispatched++;
                }
            }
        }
        return dispatched;
    }
}
