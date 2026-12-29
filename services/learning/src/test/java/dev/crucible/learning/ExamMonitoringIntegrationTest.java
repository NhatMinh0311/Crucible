package dev.crucible.learning;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.SessionsApi;
import dev.crucible.learning.infrastructure.runtime.generated.TerminalApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.CreateViewTicketRequest;
import dev.crucible.learning.infrastructure.runtime.generated.model.GetRecording200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.MachineName;
import dev.crucible.learning.infrastructure.runtime.generated.model.TerminalTicket;
import dev.crucible.platform.events.EventEnvelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử tích hợp giám sát kỳ thi SCR-27, cảnh báo CPU qua RabbitMQ, chấm ngầm định kỳ,
 * cấp vé xem trực tiếp và phân quyền xem bản ghi trên PostgreSQL 18.6 & RabbitMQ 4.3
 * (L07, L08, AC-L2.5, AC-L2.6, AC-L2.9, AC-L2.10, BR-M3.11, BR-M3.14, BR-M3.15).
 */
@SpringBootTest(properties = {
        "crucible.events.relay-interval=1h",
        "crucible.assignments.auto-submit-interval=1h",
        "crucible.notifications.email-send-interval=1h",
        "crucible.notifications.deadline-reminder-interval=1h",
        "crucible.exams.lifecycle-interval=1h",
        "crucible.exams.auto-submit-interval=1h"
})
@Import(TestcontainersConfiguration.class)
class ExamMonitoringIntegrationTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ClassRepository classRepository;
    @Autowired
    private ClassMemberRepository classMemberRepository;
    @Autowired
    private ExamRepository examRepository;
    @Autowired
    private ExamTimeAdjustmentRepository examTimeAdjustmentRepository;
    @Autowired
    private LearningAttemptRepository learningAttemptRepository;
    @Autowired
    private RabbitTemplate rabbitTemplate;
    @Autowired
    private TopicExchange crucibleEventsExchange;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private QuotaApi quotaApi;
    @MockitoBean
    private CapacityApi capacityApi;
    @MockitoBean
    private ReservationsApi reservationsApi;
    @MockitoBean
    private AttemptsApi attemptsApi;
    @MockitoBean
    private LabsApi labsApi;
    @MockitoBean
    private TerminalApi terminalApi;
    @MockitoBean
    private SessionsApi sessionsApi;
    @MockitoBean
    private JavaMailSenderImpl mailSender;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        examTimeAdjustmentRepository.deleteAll();
        learningAttemptRepository.deleteAll();
        examRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM crucible_outbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, capacityApi, reservationsApi, attemptsApi, labsApi, terminalApi, sessionsApi, mailSender);
    }

    @Test
    @DisplayName("AC_L2_5 AC_L2_6 AC_L2_9 AC_L2_10 BR_M3_11 BR_M3_14 BR_M3_15: RabbitMQ step-checked + resource-alert + recording.available -> SCR-27 monitor, view-ticket và phân quyền bản ghi")
    void endToEndExamMonitoringAndRecordingFlow() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID taId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        ClassEntity clazz = new ClassEntity("IT4060-MON", "Giám sát thi", "2026.1", instructorId, 1200, 30);
        clazz.setId(UUID.randomUUID());
        classRepository.save(clazz);

        classMemberRepository.save(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "Giảng viên", "gv@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, taId, ClassRole.TEACHING_ASSISTANT, null, "Trợ giảng", "ta@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220101", "Nguyễn Văn A", "sva@hust.edu.vn"));

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        ExamEntity exam = new ExamEntity();
        exam.setId(examId);
        exam.setClassId(clazz.getId());
        exam.setLabId(labId);
        exam.setVersionId(versionId);
        exam.setTitle("Thi cuối kỳ Linux");
        exam.setStartTime(now.minus(15, ChronoUnit.MINUTES));
        exam.setEndTime(now.plus(75, ChronoUnit.MINUTES));
        exam.setEntryDeadline(now.plus(5, ChronoUnit.MINUTES));
        exam.setFeedbackMode(ExamFeedbackMode.DISABLED);
        exam.setReservationRef("exam:" + examId);
        exam.setReservedSlots(1);
        exam.setMaxDurationMinutes(180);
        exam.setAutoCompensationMaxMinutes(15);
        exam.setExtraTimeMaxMinutes(30);
        exam.setWaitingRoomMinutes(15);
        exam.setRegradeWindowDays(7);
        exam.setStatus(ExamStatus.IN_PROGRESS);
        examRepository.save(exam);

        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, sessionId, studentId, clazz.getId(),
                AttemptContextType.EXAM, "exam:" + examId, examId, labId, versionId, 1
        );
        attempt.setStepsTotal(4);
        attempt.setMaxScore(BigDecimal.valueOf(100));
        attempt.setEffectiveDeadline(exam.getEndTime());
        learningAttemptRepository.save(attempt);

        // 1. Gửi tuần tự từng sự kiện qua RabbitMQ để tránh tranh chấp ghi đè cùng dòng learning_attempts giữa 2 listener container
        EventEnvelope<Map<String, Object>> stepChecked = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                OffsetDateTime.now(ZoneOffset.UTC), attemptId.toString(), 1L, null, "application/json",
                Map.of(
                        "attemptId", attemptId.toString(),
                        "stepId", "step-1",
                        "passed", true,
                        "score", 25.0,
                        "trigger", "PERIODIC"
                )
        );
        rabbitTemplate.convertAndSend(crucibleEventsExchange.getName(), "content.attempt.step-checked",
                jsonMapper.writeValueAsString(stepChecked));
        waitUntil(Duration.ofSeconds(15), () ->
                learningAttemptRepository.findById(attemptId).map(a -> a.getStepsPassed() == 1).orElse(false));

        EventEnvelope<Map<String, Object>> cpuAlert = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.session.resource-alert",
                OffsetDateTime.now(ZoneOffset.UTC), sessionId.toString(), 1L, null, "application/json",
                Map.of(
                        "sessionId", sessionId.toString(),
                        "ownerUserId", studentId.toString(),
                        "priority", "EXAM",
                        "action", "REPORTED",
                        "cpuRatio", 0.94,
                        "detectedAt", now.toString(),
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        );
        rabbitTemplate.convertAndSend(crucibleEventsExchange.getName(), "runtime.session.resource-alert",
                jsonMapper.writeValueAsString(cpuAlert));
        waitUntil(Duration.ofSeconds(15), () ->
                learningAttemptRepository.findById(attemptId).map(a -> a.getCpuAlertAt() != null).orElse(false));

        EventEnvelope<Map<String, Object>> recAvailable = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.recording.available",
                OffsetDateTime.now(ZoneOffset.UTC), sessionId.toString(), 2L, null, "application/json",
                Map.of(
                        "sessionId", sessionId.toString(),
                        "durationSeconds", 180,
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        );
        rabbitTemplate.convertAndSend(crucibleEventsExchange.getName(), "runtime.recording.available",
                jsonMapper.writeValueAsString(recAvailable));
        waitUntil(Duration.ofSeconds(15), () ->
                learningAttemptRepository.findById(attemptId).map(LearningAttemptEntity::isRecordingAvailable).orElse(false));

        // 2. Kiểm tra phân quyền GET /v1/exams/{examId}/monitor
        mockMvc.perform(get("/v1/exams/" + examId + "/monitor").with(userJwt(outsiderId, "INSTRUCTOR")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/v1/exams/" + examId + "/monitor").with(userJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/v1/exams/" + examId + "/monitor").with(userJwt(taId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canManageExtraTime").value(false))
                .andExpect(jsonPath("$.summary.activeCount").value(1))
                .andExpect(jsonPath("$.summary.cpuAlertCount").value(1))
                .andExpect(jsonPath("$.participants[0].stepsPassed").value(1))
                .andExpect(jsonPath("$.participants[0].stepsTotal").value(4))
                .andExpect(jsonPath("$.participants[0].cpuRatio").value(0.94))
                .andExpect(jsonPath("$.participants[0].recordingAvailable").value(true));

        // 3. Cấp vé xem trực tiếp (AC-L2.5, BR-M3.11)
        when(terminalApi.createViewTicket(eq(sessionId), any(CreateViewTicketRequest.class), eq(MachineName.MAIN)))
                .thenReturn(ResponseEntity.status(201).body(new TerminalTicket(
                        "view-secret-ticket",
                        TerminalTicket.ModeEnum.VIEW,
                        "wss://crucible.local/ws/view?ticket=view-secret-ticket",
                        OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(30)
                )));

        mockMvc.perform(post("/v1/exams/" + examId + "/participants/" + studentId + "/view-ticket")
                        .with(userJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/v1/exams/" + examId + "/participants/" + studentId + "/view-ticket")
                        .with(userJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ticket").value("view-secret-ticket"))
                .andExpect(jsonPath("$.sessionId").value(sessionId.toString()));

        // 4. Phân quyền xem bản ghi (AC-L2.9, BR-M3.11)
        when(sessionsApi.getRecording(sessionId))
                .thenReturn(ResponseEntity.ok(new GetRecording200Response(
                        URI.create("https://crucible.local/api/runtime/v1/recordings/" + sessionId + "?expires=9999&sig=abcd"),
                        OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5),
                        180
                )));

        // Trước khi PUBLISHED: sinh viên 403, giảng viên 200
        mockMvc.perform(get("/v1/attempts/" + attemptId + "/recording").with(userJwt(studentId, "STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/v1/attempts/" + attemptId + "/recording").with(userJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.durationSeconds").value(180));

        // Sau khi PUBLISHED: sinh viên xem được bản ghi của chính mình
        exam.setStatus(ExamStatus.PUBLISHED);
        exam.setPublishedAt(Instant.now());
        examRepository.save(exam);

        mockMvc.perform(get("/v1/attempts/" + attemptId + "/recording").with(userJwt(studentId, "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()));
    }

    private static void waitUntil(Duration timeout, java.util.function.BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(200);
        }
        assertThat(condition.getAsBoolean()).as("Timed out waiting for async RabbitMQ events").isTrue();
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor userJwt(UUID userId, String role) {
        List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
        return jwt().jwt(j -> j
                .subject(userId.toString())
                .claim("email", role.toLowerCase() + "@hust.edu.vn")
                .claim("name", role)
                .claim("locale", "vi")
        ).authorities(authorities);
    }
}
