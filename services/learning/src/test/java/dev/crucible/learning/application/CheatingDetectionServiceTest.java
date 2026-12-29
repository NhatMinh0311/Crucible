package dev.crucible.learning.application;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.persistence.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheatingDetectionServiceTest {

    @Mock
    private LearningAttemptRepository learningAttemptRepository;
    @Mock
    private CheatingSignalRepository cheatingSignalRepository;
    @Mock
    private ExamTerminalConnectionRepository connectionRepository;
    @Mock
    private ExamTerminalCommandRepository commandRepository;

    private CheatingDetectionService service;

    private final UUID classId = UUID.randomUUID();
    private final UUID examId = UUID.randomUUID();
    private final UUID student1 = UUID.randomUUID();
    private final UUID student2 = UUID.randomUUID();

    private LearningAttemptEntity att1;
    private LearningAttemptEntity att2;

    @BeforeEach
    void setUp() {
        service = new CheatingDetectionService(
                learningAttemptRepository, cheatingSignalRepository, connectionRepository, commandRepository
        );
        att1 = new LearningAttemptEntity(
                UUID.randomUUID(), UUID.randomUUID(), student1, classId,
                AttemptContextType.EXAM, "exam:" + examId, examId, UUID.randomUUID(), UUID.randomUUID(), 1
        );
        att1.setVariantValues(Map.of("secret_user", "alice_9812"));

        att2 = new LearningAttemptEntity(
                UUID.randomUUID(), UUID.randomUUID(), student2, classId,
                AttemptContextType.EXAM, "exam:" + examId, examId, UUID.randomUUID(), UUID.randomUUID(), 1
        );
        att2.setVariantValues(Map.of("secret_user", "bob_7741"));
    }

    @Test
    @DisplayName("AC_L3_1 BR_M3_19: Nhập tham số biến thể của thí sinh khác tạo tín hiệu VARIANT_LEAK; dán lớn tạo LARGE_PASTE")
    void onTerminalInputLine_detectsVariantLeakAndLargePaste() {
        when(learningAttemptRepository.findByContextTypeAndContextIdIn(AttemptContextType.EXAM, List.of(examId)))
                .thenReturn(List.of(att1, att2));
        when(commandRepository.findByExamIdOrderByIdAsc(examId)).thenReturn(List.of());

        boolean detected = service.onTerminalInputLine(att1, "useradd bob_7741", true, Instant.now());
        assertThat(detected).isTrue();

        ArgumentCaptor<CheatingSignalEntity> captor = ArgumentCaptor.forClass(CheatingSignalEntity.class);
        verify(cheatingSignalRepository, times(2)).save(captor.capture());

        List<CheatingSignalType> types = captor.getAllValues().stream()
                .map(CheatingSignalEntity::getSignalType)
                .toList();
        assertThat(types).containsExactlyInAnyOrder(CheatingSignalType.LARGE_PASTE, CheatingSignalType.VARIANT_LEAK);
    }

    @Test
    @DisplayName("BR_M3_19: Kết nối tương tác từ 2 IP khác nhau trong 30 phút tạo tín hiệu DUAL_IP; VIEW không tạo")
    void onTerminalConnected_detectsDualIp() {
        Instant t1 = Instant.parse("2026-12-29T02:00:00Z");
        Instant t2 = Instant.parse("2026-12-29T02:05:00Z");

        assertThat(service.onTerminalConnected(att1, "VIEW", "10.0.0.2", t2)).isFalse();
        verify(cheatingSignalRepository, never()).save(any());

        when(connectionRepository.findByAttemptIdOrderByConnectedAtDesc(att1.getAttemptId()))
                .thenReturn(List.of(new ExamTerminalConnectionEntity(examId, att1.getAttemptId(), student1, "10.0.0.1", t1)));
        when(cheatingSignalRepository.existsByExamIdAndUserIdAndSignalType(examId, student1, CheatingSignalType.DUAL_IP))
                .thenReturn(false);

        assertThat(service.onTerminalConnected(att1, "INTERACTIVE", "10.0.0.2", t2)).isTrue();
        ArgumentCaptor<CheatingSignalEntity> captor = ArgumentCaptor.forClass(CheatingSignalEntity.class);
        verify(cheatingSignalRepository).save(captor.capture());
        assertThat(captor.getValue().getSignalType()).isEqualTo(CheatingSignalType.DUAL_IP);
    }
}
