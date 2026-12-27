package dev.crucible.learning.api;

import dev.crucible.learning.application.ExamMonitoringService;
import dev.crucible.learning.application.ExamParticipationService;
import dev.crucible.learning.application.ExamReservationSyncService;
import dev.crucible.learning.application.ExamSchedulingService;
import dev.crucible.learning.application.NotificationService;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.LabSummary;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.SessionsApi;
import dev.crucible.learning.infrastructure.runtime.generated.TerminalApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.FindCapacityWindows200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.FindCapacityWindows200ResponseWindowsInner;
import dev.crucible.learning.infrastructure.security.UserContext;
import dev.crucible.platform.events.OutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpClientErrorException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class ExamControllerTest {

    private MockMvc mockMvc;

    @Mock
    private ClassRepository classRepository;
    @Mock
    private ClassMemberRepository classMemberRepository;
    @Mock
    private ExamRepository examRepository;
    @Mock
    private PublishedLabRepository publishedLabRepository;
    @Mock
    private LearningAttemptRepository learningAttemptRepository;
    @Mock
    private ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    @Mock
    private SettingRepository settingRepository;
    @Mock
    private LabsApi labsApi;
    @Mock
    private ReservationsApi reservationsApi;
    @Mock
    private CapacityApi capacityApi;
    @Mock
    private AttemptsApi attemptsApi;
    @Mock
    private TerminalApi terminalApi;
    @Mock
    private SessionsApi sessionsApi;
    @Mock
    private NotificationService notificationService;
    @Mock
    private OutboxPublisher outboxPublisher;
    @Mock
    private UserContext userContext;

    private final UUID userId = UUID.randomUUID();
    private final UUID classId = UUID.randomUUID();
    private ClassEntity sampleClazz;

    @BeforeEach
    void setUp() {
        ExamReservationSyncService syncService = new ExamReservationSyncService(
                examRepository, classRepository, classMemberRepository, reservationsApi, notificationService
        );
        ExamSchedulingService schedulingService = new ExamSchedulingService(
                classRepository, classMemberRepository, examRepository, publishedLabRepository,
                learningAttemptRepository, examTimeAdjustmentRepository, settingRepository,
                labsApi, reservationsApi, capacityApi, syncService, notificationService, outboxPublisher
        );
        ExamParticipationService participationService = new ExamParticipationService(
                classRepository, classMemberRepository, examRepository, learningAttemptRepository,
                examTimeAdjustmentRepository, attemptsApi, notificationService, UUID.randomUUID().toString()
        );
        ExamMonitoringService monitoringService = new ExamMonitoringService(
                examRepository, classMemberRepository, learningAttemptRepository,
                examTimeAdjustmentRepository, terminalApi, sessionsApi
        );
        ExamController controller = new ExamController(schedulingService, participationService, monitoringService, userContext);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        sampleClazz = new ClassEntity("IT4060", "Hệ điều hành", "2026.1", userId, 1200, 30);
        sampleClazz.setId(classId);
    }

    @Test
    @DisplayName("CR-DOC-03 mục 3.2: Người ngoài lớp gọi GET /v1/classes/{classId}/exams nhận 404 NOT_FOUND")
    void listExams_outsider_returns404() throws Exception {
        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/classes/{classId}/exams", classId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Không tìm thấy lớp học"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("AC_L2_1 BR_M3_07: Lên lịch kỳ thi gặp 409 CAPACITY_UNAVAILABLE từ M1 trả kèm số chỗ thiếu và khung giờ gợi ý")
    void createExam_capacityUnavailable_returns409WithSuggestedWindows_AC_L2_1() throws Exception {
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        ClassMemberEntity instructor = new ClassMemberEntity(sampleClazz, userId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.of(instructor));
        when(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(35L);
        when(settingRepository.findById(any())).thenReturn(Optional.empty());

        LabSummary summary = new LabSummary(
                labId, versionId, 2, "exam-lab", "Thi giữa kỳ",
                LabSummary.DifficultyEnum.INTERMEDIATE, 90, BigDecimal.valueOf(100), 4,
                List.of("linux"), "crucible/ubuntu-net:1.0", LabSummary.ProfileEnum.SMALL
        ).capabilities(List.of(LabSummary.CapabilitiesEnum.NET_ADMIN));
        when(labsApi.getLabSummary(labId)).thenReturn(ResponseEntity.ok(summary));
        when(publishedLabRepository.findById(versionId)).thenReturn(Optional.empty());
        when(publishedLabRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        String m1ProblemBody = """
                {
                  "code": "CAPACITY_UNAVAILABLE",
                  "detail": "Không đủ chỗ đặt trước",
                  "capacity": {"profile": "small", "requiredSlots": 35, "availableSlots": 20}
                }
                """;
        when(reservationsApi.createReservation(any(), any())).thenThrow(
                HttpClientErrorException.create(
                        org.springframework.http.HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY,
                        m1ProblemBody.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8
                )
        );

        OffsetDateTime winStart = OffsetDateTime.now(ZoneOffset.UTC).plusDays(2).withHour(2).withMinute(0).withSecond(0).withNano(0);
        when(capacityApi.findCapacityWindows(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(ResponseEntity.ok(new FindCapacityWindows200Response(List.of(
                        new FindCapacityWindows200ResponseWindowsInner(winStart, winStart.plusMinutes(90), 40)
                ))));

        Instant start = Instant.now().plus(24, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        String payload = String.format("""
                {
                  "labId": "%s",
                  "title": "Thi giữa kỳ",
                  "startTime": "%s",
                  "endTime": "%s",
                  "entryDeadline": "%s",
                  "feedbackMode": "RECORDED_ONLY",
                  "hintsEnabled": false
                }
                """, labId, start, start.plus(90, ChronoUnit.MINUTES), start.plus(30, ChronoUnit.MINUTES));

        mockMvc.perform(post("/v1/classes/{classId}/exams", classId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CAPACITY_UNAVAILABLE"))
                .andExpect(jsonPath("$.capacity.requiredSlots").value(35))
                .andExpect(jsonPath("$.capacity.availableSlots").value(20))
                .andExpect(jsonPath("$.suggestedWindows[0].availableSlots").value(40))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("AC_L2_7 BR_M3_12: Sinh viên vào thi lần đầu sau entry_deadline nhận 409 EXAM_ENTRY_CLOSED")
    void startExamAttempt_afterEntryDeadline_returns409ExamEntryClosed_AC_L2_7() throws Exception {
        UUID examId = UUID.randomUUID();
        ExamEntity exam = new ExamEntity();
        exam.setId(examId);
        exam.setClassId(classId);
        exam.setLabId(UUID.randomUUID());
        exam.setVersionId(UUID.randomUUID());
        exam.setTitle("Thi cuối kỳ");
        exam.setReservationRef("exam:" + examId);
        exam.setStartTime(Instant.now().minus(40, ChronoUnit.MINUTES));
        exam.setEntryDeadline(Instant.now().minus(10, ChronoUnit.MINUTES));
        exam.setEndTime(Instant.now().plus(50, ChronoUnit.MINUTES));
        exam.setStatus(ExamStatus.IN_PROGRESS);

        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(examRepository.findById(examId)).thenReturn(Optional.of(exam));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(learningAttemptRepository.findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
                AttemptContextType.EXAM, examId, userId
        )).thenReturn(Optional.empty());

        mockMvc.perform(post("/v1/exams/{examId}/attempts", examId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXAM_ENTRY_CLOSED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }
}
