package dev.crucible.learning.application;

import dev.crucible.learning.domain.AssignmentEntity;
import dev.crucible.learning.domain.AssignmentExtensionEntity;
import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LatePolicy;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.domain.PublishedLabEntity;
import dev.crucible.learning.infrastructure.persistence.AssignmentExtensionRepository;
import dev.crucible.learning.infrastructure.persistence.AssignmentRepository;
import dev.crucible.learning.infrastructure.persistence.LearningAttemptRepository;
import dev.crucible.learning.infrastructure.persistence.PublishedLabRepository;
import dev.crucible.platform.events.EventEnvelope;
import dev.crucible.platform.events.InboxGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentEventHandlerServiceTest {

    @Mock
    private InboxGuard inboxGuard;

    @Mock
    private PublishedLabRepository publishedLabRepository;

    @Mock
    private LearningAttemptRepository learningAttemptRepository;

    @Mock
    private AssignmentRepository assignmentRepository;

    @Mock
    private AssignmentExtensionRepository assignmentExtensionRepository;

    @InjectMocks
    private ContentEventHandlerService handlerService;

    @Test
    @DisplayName("Nhận sự kiện content.lab.published lưu siêu dữ liệu bài lab vào bảng published_labs")
    void handleLabPublished_savesLabMetadata() {
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.lab.published",
                OffsetDateTime.now(), labId.toString(), 1L, null, "application/json",
                Map.of(
                        "labId", labId.toString(),
                        "versionId", versionId.toString(),
                        "version", 2,
                        "slug", "linux-user-nginx",
                        "title", "Cấu hình Nginx",
                        "maxScore", 100,
                        "stepCount", 4,
                        "image", "ubuntu-nginx:1.0.0",
                        "profile", "small"
                )
        );
        when(inboxGuard.accept(event)).thenReturn(true);
        when(publishedLabRepository.findById(versionId)).thenReturn(Optional.empty());

        boolean processed = handlerService.handleEvent(event);

        assertThat(processed).isTrue();
        ArgumentCaptor<PublishedLabEntity> captor = ArgumentCaptor.forClass(PublishedLabEntity.class);
        verify(publishedLabRepository).save(captor.capture());
        assertThat(captor.getValue().getLabId()).isEqualTo(labId);
        assertThat(captor.getValue().getVersionId()).isEqualTo(versionId);
        assertThat(captor.getValue().getSlug()).isEqualTo("linux-user-nginx");
        assertThat(captor.getValue().getTitle()).isEqualTo("Cấu hình Nginx");
        assertThat(captor.getValue().getMaxScore()).isEqualByComparingTo("100");
    }

    @Test
    @DisplayName("AC_L1_1: Nhận sự kiện content.attempt.graded cập nhật điểm cuối và chuyển trạng thái lượt luyện tập sang GRADED")
    void handleAttemptGraded_updatesPracticeAttemptScore_AC_L1_1() {
        UUID attemptId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, UUID.randomUUID(), userId, UUID.randomUUID(),
                AttemptContextType.PRACTICE, "track:" + itemId, itemId, labId, UUID.randomUUID(), 1
        );

        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attemptId.toString(), 2L, null, "application/json",
                Map.of(
                        "attemptId", attemptId.toString(),
                        "userId", userId.toString(),
                        "context", Map.of("type", "PRACTICE", "ref", "track:" + itemId),
                        "labId", labId.toString(),
                        "versionId", UUID.randomUUID().toString(),
                        "score", 85.5,
                        "maxScore", 100.0,
                        "gradedAt", OffsetDateTime.now().toString(),
                        "adjusted", false
                )
        );
        when(inboxGuard.accept(event)).thenReturn(true);
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));

        boolean processed = handlerService.handleEvent(event);

        assertThat(processed).isTrue();
        assertThat(attempt.getState()).isEqualTo(LearningAttemptState.GRADED);
        assertThat(attempt.getRawScore()).isEqualByComparingTo("85.5");
        assertThat(attempt.getFinalScore()).isEqualByComparingTo("85.5");
        assertThat(attempt.getMaxScore()).isEqualByComparingTo("100.0");
        assertThat(attempt.getGradedAt()).isNotNull();
        verify(learningAttemptRepository).save(attempt);
    }

    @Test
    @DisplayName("Sự kiện trùng lặp bị InboxGuard từ chối sẽ không được xử lý lại")
    void handleEvent_duplicateIgnoredByInboxGuard() {
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), UUID.randomUUID().toString(), 1L, null, "application/json",
                Map.of("attemptId", UUID.randomUUID().toString())
        );
        when(inboxGuard.accept(event)).thenReturn(false);

        boolean processed = handlerService.handleEvent(event);

        assertThat(processed).isFalse();
        verifyNoInteractions(publishedLabRepository, learningAttemptRepository);
    }

    @Test
    @DisplayName("Nhận xét PR #57 #1: content.attempt.step-checked theo dõi theo stepId — chấm ngầm lặp không đếm trùng và trượt lại thì giảm stepsPassed")
    void handleAttemptStepChecked_tracksByStepId_preventsDuplicateCountAndHandlesRegression() {
        UUID attemptId = UUID.randomUUID();
        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                AttemptContextType.PRACTICE, "track:1", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1
        );
        attempt.setStepsTotal(4);

        when(inboxGuard.accept(any())).thenReturn(true);
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));

        // 3 lần chấm ngầm PERIODIC liên tiếp cùng stepId = createUser, passed = true -> stepsPassed luôn là 1
        for (long seq = 1; seq <= 3; seq++) {
            EventEnvelope<Map<String, Object>> periodic = new EventEnvelope<>(
                    "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                    OffsetDateTime.now(), attemptId.toString(), seq, null, "application/json",
                    Map.of("attemptId", attemptId.toString(), "stepId", "createUser", "passed", true, "score", 25, "trigger", "PERIODIC")
            );
            assertThat(handlerService.handleEvent(periodic)).isTrue();
            assertThat(attempt.getStepsPassed()).isEqualTo(1);
        }

        // Bước thứ 2 đạt -> stepsPassed = 2
        EventEnvelope<Map<String, Object>> step2Pass = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                OffsetDateTime.now(), attemptId.toString(), 4L, null, "application/json",
                Map.of("attemptId", attemptId.toString(), "stepId", "configNginx", "passed", true, "score", 50, "trigger", "LEARNER")
        );
        assertThat(handlerService.handleEvent(step2Pass)).isTrue();
        assertThat(attempt.getStepsPassed()).isEqualTo(2);

        // Học viên làm hỏng bước createUser -> passed = false -> stepsPassed giảm còn 1
        EventEnvelope<Map<String, Object>> step1Fail = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                OffsetDateTime.now(), attemptId.toString(), 5L, null, "application/json",
                Map.of("attemptId", attemptId.toString(), "stepId", "createUser", "passed", false, "score", 25, "trigger", "PERIODIC")
        );
        assertThat(handlerService.handleEvent(step1Fail)).isTrue();
        assertThat(attempt.getStepsPassed()).isEqualTo(1);

        // Lượt đã GRADED -> bỏ qua
        attempt.setState(LearningAttemptState.GRADED);
        EventEnvelope<Map<String, Object>> afterGraded = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                OffsetDateTime.now(), attemptId.toString(), 6L, null, "application/json",
                Map.of("attemptId", attemptId.toString(), "stepId", "createUser", "passed", true, "score", 100)
        );
        assertThat(handlerService.handleEvent(afterGraded)).isFalse();
        assertThat(attempt.getStepsPassed()).isEqualTo(1);
    }

    @Test
    @DisplayName("Nhận xét PR #57 #6: Sự kiện content.attempt.* cho attemptId chưa có trong learning_attempts trả false an toàn")
    void handleAttemptEvent_unknownAttemptId_returnsFalse() {
        UUID missingAttemptId = UUID.randomUUID();
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), missingAttemptId.toString(), 1L, null, "application/json",
                Map.of("attemptId", missingAttemptId.toString(), "score", 100, "maxScore", 100)
        );
        when(inboxGuard.accept(event)).thenReturn(true);
        when(learningAttemptRepository.findById(missingAttemptId)).thenReturn(Optional.empty());

        assertThat(handlerService.handleEvent(event)).isFalse();
        verify(learningAttemptRepository, never()).save(any());
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Nhận content.attempt.graded cho bài tập nộp muộn 1 ngày tự tính late_days và final_score sau phạt")
    void handleAttemptGraded_assignmentLateSubmission_appliesPenalty_AC_L1_4() {
        UUID attemptId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();

        OffsetDateTime dueAt = OffsetDateTime.parse("2026-12-10T16:59:00Z");
        OffsetDateTime submittedLateAt = dueAt.plusHours(3); // muộn 3 giờ -> 1 ngày muộn

        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT1", null, dueAt.toInstant(), 3,
                LatePolicy.ALLOW_LATE, new BigDecimal("0.2000"), 3
        );
        assignment.setId(assignmentId);

        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, UUID.randomUUID(), userId, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + assignmentId, assignmentId, labId, UUID.randomUUID(), 1
        );
        attempt.setSubmittedAt(submittedLateAt.toInstant());

        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                submittedLateAt.plusMinutes(1), attemptId.toString(), 2L, null, "application/json",
                Map.of(
                        "attemptId", attemptId.toString(),
                        "score", 95,
                        "maxScore", 100,
                        "gradedAt", submittedLateAt.plusMinutes(1).toString(),
                        "adjusted", false
                )
        );

        when(inboxGuard.accept(event)).thenReturn(true);
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(assignmentExtensionRepository.findByAssignmentIdAndUserId(assignmentId, userId)).thenReturn(Optional.empty());

        boolean processed = handlerService.handleEvent(event);

        assertThat(processed).isTrue();
        assertThat(attempt.getState()).isEqualTo(LearningAttemptState.GRADED);
        assertThat(attempt.getLateDays()).isEqualTo(1);
        assertThat(attempt.getRawScore()).isEqualByComparingTo("95");
        assertThat(attempt.getFinalScore()).isEqualByComparingTo("76.00");
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Sự kiện content.attempt.graded đến trước tác vụ tự nộp chặn mốc nộp bằng effective_deadline (không cộng dư 1 ngày)")
    void handleAttemptGraded_beforeAutoSubmit_clampsSubmittedAtToEffectiveDeadline_AC_L1_4() {
        UUID attemptId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();
        UUID classId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();

        OffsetDateTime dueAt = OffsetDateTime.parse("2026-12-15T10:00:00Z");
        OffsetDateTime effectiveDeadline = dueAt.plusDays(2); // ALLOW_LATE maxLateDays = 2
        OffsetDateTime gradedAfterDeadline = effectiveDeadline.plusSeconds(45);

        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT nộp muộn", null, dueAt.toInstant(), 2,
                LatePolicy.ALLOW_LATE, new BigDecimal("0.2000"), 2
        );
        assignment.setId(assignmentId);

        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, UUID.randomUUID(), userId, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + assignmentId, assignmentId, labId, UUID.randomUUID(), 1
        );
        attempt.setEffectiveDeadline(effectiveDeadline.toInstant());
        // submittedAt đang null vì sự kiện chấm đến trước AutoSubmitAssignmentsTask

        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                gradedAfterDeadline, attemptId.toString(), 2L, null, "application/json",
                Map.of(
                        "attemptId", attemptId.toString(),
                        "score", 100,
                        "maxScore", 100,
                        "gradedAt", gradedAfterDeadline.toString(),
                        "adjusted", false
                )
        );

        when(inboxGuard.accept(event)).thenReturn(true);
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(assignmentExtensionRepository.findByAssignmentIdAndUserId(assignmentId, userId)).thenReturn(Optional.empty());

        boolean processed = handlerService.handleEvent(event);

        assertThat(processed).isTrue();
        assertThat(attempt.getState()).isEqualTo(LearningAttemptState.GRADED);
        assertThat(attempt.getSubmittedAt()).isEqualTo(effectiveDeadline.toInstant());
        assertThat(attempt.getLateDays()).isEqualTo(2);
        assertThat(attempt.getFinalScore()).isEqualByComparingTo("60.00");
    }
}
