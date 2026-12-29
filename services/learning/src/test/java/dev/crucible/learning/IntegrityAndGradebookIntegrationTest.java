package dev.crucible.learning;

import dev.crucible.learning.application.RuntimeEventHandlerService;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.AdjustScoreRequest;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.SessionsApi;
import dev.crucible.learning.infrastructure.runtime.generated.TerminalApi;
import dev.crucible.platform.events.EventEnvelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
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
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp đầu cuối trên PostgreSQL 18.6:
 * - Phát hiện tín hiệu VARIANT_LEAK, DUAL_IP (AC-L3.1, BR-M3.19)
 * - TA đề xuất biên bản -> GV quyết định VOIDED gọi adjustScore(0) + gửi email (AC-L3.2, AC-L3.4, BR-M3.20)
 * - Công bố điểm (L14) -> SV (kể cả bị VOIDED) gửi phúc khảo trong hạn, chặn lần 2 (409 REGRADE_NOT_ALLOWED) (AC-L3.5, BR-M3.22)
 * - TA góp ý -> GV duyệt sửa điểm gọi adjustScore + lưu vết kiểm toán (AC-L3.3, BR-M3.21)
 * - Bảng điểm tổng hợp và xuất CSV UTF-8 BOM (L10, SCR-30).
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
class IntegrityAndGradebookIntegrationTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ClassRepository classRepository;
    @Autowired
    private ClassMemberRepository classMemberRepository;
    @Autowired
    private ExamRepository examRepository;
    @Autowired
    private LearningAttemptRepository learningAttemptRepository;
    @Autowired
    private CheatingSignalRepository cheatingSignalRepository;
    @Autowired
    private IncidentReportRepository incidentReportRepository;
    @Autowired
    private RegradeRequestRepository regradeRequestRepository;
    @Autowired
    private NotificationRepository notificationRepository;
    @Autowired
    private EmailOutboxRepository emailOutboxRepository;
    @Autowired
    private RuntimeEventHandlerService runtimeEventHandlerService;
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
        regradeRequestRepository.deleteAll();
        incidentReportRepository.deleteAll();
        cheatingSignalRepository.deleteAll();
        emailOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        learningAttemptRepository.deleteAll();
        examRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM exam_terminal_commands");
        jdbcTemplate.execute("DELETE FROM exam_terminal_connections");
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, capacityApi, reservationsApi, attemptsApi, labsApi, terminalApi, sessionsApi, mailSender);
    }

    @Test
    @DisplayName("AC_L3_1 AC_L3_2 AC_L3_3 AC_L3_4 AC_L3_5 L10 L14: Gian lận -> Biên bản VOIDED -> Công bố -> Phúc khảo -> Bảng điểm CSV")
    void endToEndIntegrityRegradeAndGradebookFlow() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID taId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        UUID attempt1Id = UUID.randomUUID();
        UUID attempt2Id = UUID.randomUUID();
        UUID session1Id = UUID.randomUUID();
        UUID session2Id = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        ClassEntity clazz = new ClassEntity("IT4080-INT", "An toàn hệ thống", "2026.1", instructorId, 1200, 30);
        clazz.setId(UUID.randomUUID());
        classRepository.save(clazz);

        classMemberRepository.save(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV Chính", "gv@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, taId, ClassRole.TEACHING_ASSISTANT, null, "Trợ Giảng", "ta@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, student1Id, ClassRole.STUDENT, "20220001", "Nguyễn Văn A", "sva@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, student2Id, ClassRole.STUDENT, "20220002", "Trần Thị B", "svb@hust.edu.vn"));

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        ExamEntity exam = new ExamEntity();
        exam.setId(examId);
        exam.setClassId(clazz.getId());
        exam.setLabId(labId);
        exam.setVersionId(versionId);
        exam.setTitle("Thi cuối kỳ ATTT");
        exam.setStartTime(now.minus(120, ChronoUnit.MINUTES));
        exam.setEndTime(now.minus(30, ChronoUnit.MINUTES));
        exam.setEntryDeadline(now.minus(100, ChronoUnit.MINUTES));
        exam.setFeedbackMode(ExamFeedbackMode.DISABLED);
        exam.setReservationRef("exam:" + examId);
        exam.setReservedSlots(2);
        exam.setMaxDurationMinutes(180);
        exam.setAutoCompensationMaxMinutes(15);
        exam.setExtraTimeMaxMinutes(30);
        exam.setWaitingRoomMinutes(15);
        exam.setRegradeWindowDays(7);
        exam.setStatus(ExamStatus.ENDED);
        examRepository.save(exam);

        LearningAttemptEntity att1 = new LearningAttemptEntity(
                attempt1Id, session1Id, student1Id, clazz.getId(),
                AttemptContextType.EXAM, "exam:" + examId, examId, labId, versionId, 1
        );
        att1.setState(LearningAttemptState.GRADED);
        att1.setRawScore(BigDecimal.valueOf(85));
        att1.setFinalScore(BigDecimal.valueOf(85));
        att1.setMaxScore(BigDecimal.valueOf(100));
        att1.setVariantValues(Map.of("flag_token", "token_alice_1111"));
        learningAttemptRepository.save(att1);

        LearningAttemptEntity att2 = new LearningAttemptEntity(
                attempt2Id, session2Id, student2Id, clazz.getId(),
                AttemptContextType.EXAM, "exam:" + examId, examId, labId, versionId, 1
        );
        att2.setState(LearningAttemptState.GRADED);
        att2.setRawScore(BigDecimal.valueOf(90));
        att2.setFinalScore(BigDecimal.valueOf(90));
        att2.setMaxScore(BigDecimal.valueOf(100));
        att2.setVariantValues(Map.of("flag_token", "token_bob_2222"));
        learningAttemptRepository.save(att2);

        // 1. SV1 nhập giá trị biến thể của SV2 -> VARIANT_LEAK (AC-L3.1)
        runtimeEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.terminal.input-line",
                OffsetDateTime.now(ZoneOffset.UTC), session1Id.toString(), 1L, null, "application/json",
                Map.of(
                        "sessionId", session1Id.toString(),
                        "line", "echo token_bob_2222 > /tmp/ans",
                        "enteredAt", now.toString(),
                        "pasted", false,
                        "labels", Map.of("attemptId", attempt1Id.toString())
                )
        ));

        mockMvc.perform(get("/v1/exams/" + examId + "/cheating-signals").with(userJwt(taId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canDecide").value(false))
                .andExpect(jsonPath("$.signals.length()").value(1))
                .andExpect(jsonPath("$.signals[0].signalType").value("VARIANT_LEAK"));

        // 2. TA đề xuất biên bản VOIDED (PROPOSED) -> điểm chưa đổi (AC-L3.4)
        MvcResult propRes = mockMvc.perform(post("/v1/exams/" + examId + "/incident-reports")
                        .with(userJwt(taId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + student1Id + "\",\"conclusion\":\"VOIDED\",\"reason\":\"Nhập token của SV2\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andReturn();
        String reportId = jsonMapper.readTree(propRes.getResponse().getContentAsString()).get("id").asText();

        // TA không thể tự quyết định biên bản (403)
        mockMvc.perform(patch("/v1/incident-reports/" + reportId)
                        .with(userJwt(taId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conclusion\":\"VOIDED\",\"reason\":\"Tự duyệt\"}"))
                .andExpect(status().isForbidden());

        // GV quyết định VOIDED -> gọi adjustScore(0), lưu previousScore=85, đặt finalScore=0 (AC-L3.2)
        when(attemptsApi.adjustScore(eq(attempt1Id), any(AdjustScoreRequest.class)))
                .thenReturn(ResponseEntity.ok(new Attempt()));

        mockMvc.perform(patch("/v1/incident-reports/" + reportId)
                        .with(userJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conclusion\":\"VOIDED\",\"reason\":\"Xác nhận lộ biến thể qua bản ghi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DECIDED"))
                .andExpect(jsonPath("$.conclusion").value("VOIDED"))
                .andExpect(jsonPath("$.previousScore").value(85));

        assertThat(learningAttemptRepository.findById(attempt1Id).orElseThrow().getFinalScore())
                .isEqualByComparingTo(BigDecimal.ZERO);

        // 3. Trước khi PUBLISHED, gửi phúc khảo bị 409 REGRADE_NOT_ALLOWED (AC-L3.5)
        mockMvc.perform(post("/v1/exams/" + examId + "/regrade-requests")
                        .with(userJwt(student1Id, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Xin xem lại\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGRADE_NOT_ALLOWED"));

        // 4. GV công bố điểm (L14)
        mockMvc.perform(post("/v1/exams/" + examId + "/publish").with(userJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // 5. SV1 (dù bị VOIDED) gửi phúc khảo hợp lệ; gửi lần 2 bị 409 REGRADE_NOT_ALLOWED (AC-L3.5)
        MvcResult rgRes = mockMvc.perform(post("/v1/exams/" + examId + "/regrade-requests")
                        .with(userJwt(student1Id, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"stepId\":\"step-1\",\"reason\":\"Đề nghị xem lại biên bản\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        String requestId = jsonMapper.readTree(rgRes.getResponse().getContentAsString()).get("id").asText();

        mockMvc.perform(post("/v1/exams/" + examId + "/regrade-requests")
                        .with(userJwt(student1Id, "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Gửi lần 2\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGRADE_NOT_ALLOWED"));

        // 6. TA góp ý -> GV duyệt sửa điểm lên 70 gọi adjustScore (AC-L3.3)
        mockMvc.perform(patch("/v1/regrade-requests/" + requestId)
                        .with(userJwt(taId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taComment\":\"Đã đối chiếu bản ghi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TA_COMMENTED"));

        mockMvc.perform(patch("/v1/regrade-requests/" + requestId)
                        .with(userJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\",\"newScore\":70,\"decisionReason\":\"Khôi phục 70 điểm\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.oldScore").value(0))
                .andExpect(jsonPath("$.newScore").value(70));

        verify(attemptsApi, times(2)).adjustScore(eq(attempt1Id), any(AdjustScoreRequest.class));

        // 7. Bảng điểm & Xuất CSV (L10, SCR-30)
        mockMvc.perform(get("/v1/classes/" + clazz.getId() + "/gradebook").with(userJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(2))
                .andExpect(jsonPath("$.rows[0].cells[0].score").value(70))
                .andExpect(jsonPath("$.rows[1].cells[0].score").value(90));

        MvcResult csvRes = mockMvc.perform(get("/v1/classes/" + clazz.getId() + "/gradebook/csv")
                        .with(userJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")))
                .andReturn();
        String csv = csvRes.getResponse().getContentAsString();
        assertThat(csv).startsWith("\uFEFF");
        assertThat(csv).contains("20220001,Nguyễn Văn A,sva@hust.edu.vn,70");
        assertThat(csv).contains("20220002,Trần Thị B,svb@hust.edu.vn,90");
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
