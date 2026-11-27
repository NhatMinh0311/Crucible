package dev.crucible.learning.application;

import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.domain.PublishedLabEntity;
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
    @DisplayName("Sự kiện content.attempt.step-checked không vượt quá stepsTotal và bỏ qua nếu lượt đã GRADED")
    void handleAttemptStepChecked_capsStepsTotalAndIgnoresGraded() {
        UUID attemptId = UUID.randomUUID();
        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                AttemptContextType.PRACTICE, "track:1", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1
        );
        attempt.setStepsTotal(2);
        attempt.setStepsPassed(2);

        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                OffsetDateTime.now(), attemptId.toString(), 3L, null, "application/json",
                Map.of("attemptId", attemptId.toString(), "passed", true, "score", 100)
        );
        when(inboxGuard.accept(event)).thenReturn(true);
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));

        assertThat(handlerService.handleEvent(event)).isTrue();
        assertThat(attempt.getStepsPassed()).isEqualTo(2);

        attempt.setState(LearningAttemptState.GRADED);
        assertThat(handlerService.handleEvent(event)).isFalse();
    }
}
