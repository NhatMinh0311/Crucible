package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.AttemptRecordingResponse;
import dev.crucible.learning.api.generated.model.ExamViewTicketResponse;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.SessionsApi;
import dev.crucible.learning.infrastructure.runtime.generated.TerminalApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.CreateViewTicketRequest;
import dev.crucible.learning.infrastructure.runtime.generated.model.GetRecording200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.MachineName;
import dev.crucible.learning.infrastructure.runtime.generated.model.TerminalTicket;
import dev.crucible.platform.events.EventEnvelope;
import dev.crucible.platform.events.InboxGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExamMonitoringServiceTest {

    @Mock
    private ExamRepository examRepository;
    @Mock
    private ClassMemberRepository classMemberRepository;
    @Mock
    private LearningAttemptRepository learningAttemptRepository;
    @Mock
    private ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    @Mock
    private TerminalApi terminalApi;
    @Mock
    private SessionsApi sessionsApi;
    @Mock
    private InboxGuard inboxGuard;

    private ExamMonitoringService monitoringService;
    private RuntimeEventHandlerService runtimeEventHandlerService;

    private final UUID classId = UUID.randomUUID();
    private final UUID examId = UUID.randomUUID();
    private final UUID instructorId = UUID.randomUUID();
    private final UUID taId = UUID.randomUUID();
    private final UUID studentId = UUID.randomUUID();
    private final UUID otherStudentId = UUID.randomUUID();
    private final UUID outsiderId = UUID.randomUUID();
    private final UUID attemptId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();

    private ClassEntity clazz;
    private ExamEntity exam;
    private LearningAttemptEntity attempt;

    @BeforeEach
    void setUp() {
        monitoringService = new ExamMonitoringService(
                examRepository, classMemberRepository, learningAttemptRepository,
                examTimeAdjustmentRepository, terminalApi, sessionsApi
        );
        runtimeEventHandlerService = new RuntimeEventHandlerService(inboxGuard, learningAttemptRepository);

        clazz = new ClassEntity("IT4060", "Hệ điều hành", "2026.1", instructorId, 1200, 30);
        clazz.setId(classId);

        exam = new ExamEntity();
        exam.setId(examId);
        exam.setClassId(classId);
        exam.setTitle("Thi giữa kỳ");
        exam.setStartTime(Instant.now().minusSeconds(600));
        exam.setEndTime(Instant.now().plusSeconds(3000));
        exam.setEntryDeadline(Instant.now().plusSeconds(600));
        exam.setFeedbackMode(ExamFeedbackMode.DISABLED);
        exam.setStatus(ExamStatus.IN_PROGRESS);
        exam.setAutoCompensationMaxMinutes(15);
        exam.setExtraTimeMaxMinutes(30);

        attempt = new LearningAttemptEntity(
                attemptId, sessionId, studentId, classId,
                AttemptContextType.EXAM, "exam:" + examId, examId,
                UUID.randomUUID(), UUID.randomUUID(), 1
        );
        attempt.setState(LearningAttemptState.ACTIVE);
    }

    @Test
    @DisplayName("AC_L2_5 BR_M3_11: Giảng viên và TA lấy được vé xem trực tiếp; sinh viên nhận 403; người ngoài lớp nhận 404")
    void createViewTicket_enforcesRoleAndMembership() {
        when(examRepository.findById(examId)).thenReturn(Optional.of(exam));
        when(classMemberRepository.findByClazzIdAndUserId(classId, outsiderId)).thenReturn(Optional.empty());
        when(classMemberRepository.findByClazzIdAndUserId(classId, studentId))
                .thenReturn(Optional.of(new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn")));
        when(classMemberRepository.findByClazzIdAndUserId(classId, taId))
                .thenReturn(Optional.of(new ClassMemberEntity(clazz, taId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn")));

        assertThatThrownBy(() -> monitoringService.createViewTicket(examId, studentId, outsiderId, false))
                .isInstanceOf(ProblemException.class)
                .extracting(e -> ((ProblemException) e).getStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);

        assertThatThrownBy(() -> monitoringService.createViewTicket(examId, studentId, studentId, false))
                .isInstanceOf(ProblemException.class)
                .extracting(e -> ((ProblemException) e).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);

        when(learningAttemptRepository.findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                AttemptContextType.EXAM, examId, studentId)).thenReturn(Optional.of(attempt));

        TerminalTicket m1Ticket = new TerminalTicket(
                "opaque-ticket",
                TerminalTicket.ModeEnum.VIEW,
                "wss://crucible.local/ws/view?ticket=opaque-ticket",
                OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(30)
        );
        when(terminalApi.createViewTicket(eq(sessionId), any(CreateViewTicketRequest.class), eq(MachineName.MAIN)))
                .thenReturn(ResponseEntity.status(201).body(m1Ticket));

        ExamViewTicketResponse resp = monitoringService.createViewTicket(examId, studentId, taId, false);
        assertThat(resp.getTicket()).isEqualTo("opaque-ticket");
        assertThat(resp.getWsUrl()).contains("wss://crucible.local");
        assertThat(resp.getSessionId()).isEqualTo(sessionId);
    }

    @Test
    @DisplayName("AC_L2_9 BR_M3_11: Trước khi PUBLISHED sinh viên xem bản ghi bị 403; sau PUBLISHED xem được của mình nhưng 403 với bạn khác")
    void getAttemptRecording_enforcesPublishedAndOwnership() {
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));
        when(examRepository.findById(examId)).thenReturn(Optional.of(exam));
        when(classMemberRepository.findByClazzIdAndUserId(classId, studentId))
                .thenReturn(Optional.of(new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn")));
        when(classMemberRepository.findByClazzIdAndUserId(classId, otherStudentId))
                .thenReturn(Optional.of(new ClassMemberEntity(clazz, otherStudentId, ClassRole.STUDENT, "20220002", "SV2", "sv2@hust.edu.vn")));
        when(classMemberRepository.findByClazzIdAndUserId(classId, instructorId))
                .thenReturn(Optional.of(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn")));

        // Kỳ thi đang ENDED (chưa PUBLISHED) -> sinh viên bị 403
        exam.setStatus(ExamStatus.ENDED);
        assertThatThrownBy(() -> monitoringService.getAttemptRecording(attemptId, studentId, false))
                .isInstanceOf(ProblemException.class)
                .extracting(e -> ((ProblemException) e).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Giảng viên xem được ngay cả khi chưa PUBLISHED
        GetRecording200Response m1Rec = new GetRecording200Response(
                URI.create("https://crucible.local/api/runtime/v1/recordings/" + sessionId + "?expires=123&sig=abc"),
                OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5),
                245
        );
        when(sessionsApi.getRecording(sessionId)).thenReturn(ResponseEntity.ok(m1Rec));

        AttemptRecordingResponse gvRec = monitoringService.getAttemptRecording(attemptId, instructorId, false);
        assertThat(gvRec.getDurationSeconds()).isEqualTo(245);

        // Kỳ thi đã PUBLISHED -> chủ lượt xem được, sinh viên khác vẫn bị 403
        exam.setStatus(ExamStatus.PUBLISHED);
        AttemptRecordingResponse ownRec = monitoringService.getAttemptRecording(attemptId, studentId, false);
        assertThat(ownRec.getUrl()).isEqualTo(m1Rec.getUrl());

        assertThatThrownBy(() -> monitoringService.getAttemptRecording(attemptId, otherStudentId, false))
                .isInstanceOf(ProblemException.class)
                .extracting(e -> ((ProblemException) e).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("AC_L2_10 BR_M3_15 L08: runtime.session.resource-alert EXAM/REPORTED ghi cpu_alert_at/cpu_ratio; PRACTICE bị bỏ qua; recording.available đặt cờ true")
    void runtimeEvents_handleResourceAlertAndRecordingAvailable() {
        when(inboxGuard.accept(any())).thenReturn(true);
        when(learningAttemptRepository.findById(attemptId)).thenReturn(Optional.of(attempt));

        // 1. PRACTICE + WARNED -> bỏ qua
        EventEnvelope<Map<String, Object>> practiceAlert = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.session.resource-alert",
                OffsetDateTime.now(ZoneOffset.UTC), sessionId.toString(), 1L, null, "application/json",
                Map.of(
                        "sessionId", sessionId.toString(),
                        "priority", "PRACTICE",
                        "action", "WARNED",
                        "cpuRatio", 0.95,
                        "detectedAt", "2026-12-27T08:00:00Z",
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        );
        assertThat(runtimeEventHandlerService.handleEvent(practiceAlert)).isFalse();
        assertThat(attempt.getCpuAlertAt()).isNull();

        // 2. EXAM + REPORTED -> ghi cpu_alert_at & cpu_ratio
        EventEnvelope<Map<String, Object>> examAlert = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.session.resource-alert",
                OffsetDateTime.now(ZoneOffset.UTC), sessionId.toString(), 2L, null, "application/json",
                Map.of(
                        "sessionId", sessionId.toString(),
                        "priority", "EXAM",
                        "action", "REPORTED",
                        "cpuRatio", 0.9325,
                        "detectedAt", "2026-12-27T08:05:00Z",
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        );
        assertThat(runtimeEventHandlerService.handleEvent(examAlert)).isTrue();
        assertThat(attempt.getCpuAlertAt()).isEqualTo(Instant.parse("2026-12-27T08:05:00Z"));
        assertThat(attempt.getCpuRatio()).isEqualByComparingTo(new BigDecimal("0.9325"));

        // 3. runtime.recording.available -> đặt recordingAvailable = true
        EventEnvelope<Map<String, Object>> recEvent = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.recording.available",
                OffsetDateTime.now(ZoneOffset.UTC), sessionId.toString(), 3L, null, "application/json",
                Map.of(
                        "sessionId", sessionId.toString(),
                        "durationSeconds", 300,
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        );
        assertThat(runtimeEventHandlerService.handleEvent(recEvent)).isTrue();
        assertThat(attempt.isRecordingAvailable()).isTrue();
    }
}
