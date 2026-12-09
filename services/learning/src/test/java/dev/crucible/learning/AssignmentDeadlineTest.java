package dev.crucible.learning;

import dev.crucible.learning.application.AutoSubmitAssignmentsTask;
import dev.crucible.learning.application.ContentEventHandlerService;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.GetCapacity200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.Profile;
import dev.crucible.learning.infrastructure.runtime.generated.model.QuotaAccount;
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
import org.springframework.mock.web.MockMultipartFile;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp hạn nộp bài tập, gia hạn riêng, tự động nộp quá hạn và tính điểm phạt nộp muộn
 * trên PostgreSQL 18.6 (AC-L1.2, AC-L1.4, BR-M3.02, BR-M3.04).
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
class AssignmentDeadlineTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private ClassRepository classRepository;
    @Autowired
    private ClassMemberRepository classMemberRepository;
    @Autowired
    private AssignmentRepository assignmentRepository;
    @Autowired
    private AssignmentExtensionRepository assignmentExtensionRepository;
    @Autowired
    private LearningAttemptRepository learningAttemptRepository;
    @Autowired
    private PublishedLabRepository publishedLabRepository;
    @Autowired
    private AutoSubmitAssignmentsTask autoSubmitAssignmentsTask;
    @Autowired
    private ContentEventHandlerService contentEventHandlerService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private QuotaApi quotaApi;
    @MockitoBean
    private CapacityApi capacityApi;
    @MockitoBean
    private AttemptsApi attemptsApi;
    @MockitoBean
    private LabsApi labsApi;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        learningAttemptRepository.deleteAll();
        assignmentExtensionRepository.deleteAll();
        assignmentRepository.deleteAll();
        publishedLabRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM email_outbox");
        jdbcTemplate.execute("DELETE FROM notifications");
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, capacityApi, attemptsApi, labsApi);

        when(quotaApi.getQuotaAccount(any())).thenReturn(ResponseEntity.ok(
                new QuotaAccount("instructor:default", 6000, 100, 120, 2, OffsetDateTime.now())
                        .allocatedWeeklyMinutes(1200)
        ));
        when(capacityApi.getCapacity(any(), any(), any())).thenReturn(ResponseEntity.ok(
                new GetCapacity200Response(Profile.SMALL, 100, 0, 100)
        ));
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor tokenOf(
            UUID userId, String email, String name, String... roles) {
        GrantedAuthority[] authorities = java.util.Arrays.stream(roles)
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toArray(GrantedAuthority[]::new);
        return jwt()
                .jwt(j -> {
                    j.subject(userId.toString());
                    j.claim("email", email);
                    j.claim("name", name);
                    j.claim("locale", "vi");
                    j.claim("realm_access", Map.of("roles", List.of(roles)));
                })
                .authorities(authorities);
    }

    private UUID createClassWithTwoStudents(UUID instructorId, UUID student1Id, UUID student2Id, String code) throws Exception {
        MvcResult createRes = mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "code": "%s",
                                  "name": "Hệ điều hành Linux",
                                  "semester": "2026.1",
                                  "weeklyMinutes": 1200,
                                  "maxConcurrentSessions": 30
                                }
                                """, code)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID classId = UUID.fromString(
                jsonMapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("id").asString()
        );

        String csv = """
                student_id,full_name,email
                20220001,Sinh Viên Một,sv1@sis.hust.edu.vn
                20220002,Sinh Viên Hai,sv2@sis.hust.edu.vn
                """;
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(new MockMultipartFile("file", "students.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(student2Id, "sv2@sis.hust.edu.vn", "Sinh Viên Hai", "STUDENT")))
                .andExpect(status().isOk());

        return classId;
    }

    @Test
    @DisplayName("AC_L1_2 BR_M3_02: Quá hạn REJECT trả 409 ASSIGNMENT_CLOSED; gia hạn riêng mở lại, cập nhật effective_deadline và AutoSubmitAssignmentsTask gọi submitAttempt")
    void overdueAssignment_extensionAndAutoSubmit_AC_L1_2() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID classId = createClassWithTwoStudents(instructorId, student1Id, student2Id, "IT3070-A1");

        UUID labId = UUID.randomUUID();
        publishedLabRepository.save(new PublishedLabEntity(
                UUID.randomUUID(), labId, 1, "linux-1", "Bài 1", BigDecimal.valueOf(100), 4, "ubuntu-nginx", "small", Instant.now()
        ));

        // Tạo trực tiếp bài tập đã quá hạn 1 giờ (REJECT) để kiểm thử 409 ASSIGNMENT_CLOSED và gia hạn riêng
        AssignmentEntity overdueAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "Bài tập quá hạn", null,
                Instant.now().minus(1, ChronoUnit.HOURS), 3, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));

        // Cả 2 sinh viên chưa gia hạn đều nhận 409 ASSIGNMENT_CLOSED
        mockMvc.perform(post("/v1/assignments/{id}/attempts", overdueAssignment.getId())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ASSIGNMENT_CLOSED"));

        // Giảng viên cấp gia hạn riêng cho sinh viên 1 thêm 2 ngày
        Instant extDue = Instant.now().plus(2, ChronoUnit.DAYS);
        mockMvc.perform(post("/v1/assignments/{id}/extensions", overdueAssignment.getId())
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "userId": "%s",
                                  "extendedDueAt": "%s",
                                  "reason": "Nghỉ ốm có giấy xác nhận"
                                }
                                """, student1Id, extDue)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(student1Id.toString()))
                .andExpect(jsonPath("$.reason").value("Nghỉ ốm có giấy xác nhận"));

        // Sinh viên 2 không được thấy danh sách extensions riêng tư của sinh viên 1 và vẫn bị 409 ASSIGNMENT_CLOSED
        mockMvc.perform(get("/v1/classes/{classId}/assignments", classId)
                        .with(tokenOf(student2Id, "sv2@sis.hust.edu.vn", "Sinh Viên Hai", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].extensions").doesNotExist())
                .andExpect(jsonPath("$[0].myExtension").doesNotExist())
                .andExpect(jsonPath("$[0].canStart").value(false));

        // Sinh viên 1 tạo lượt thành công (chuyển tiếp Idempotency-Key) -> 201 CREATED
        UUID attemptId = UUID.randomUUID();
        UUID clientIdemKey = UUID.randomUUID();
        when(attemptsApi.createAttempt(org.mockito.ArgumentMatchers.eq(clientIdemKey), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(attemptId, labId, UUID.randomUUID(), student1Id,
                        new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, "assignment:" + overdueAssignment.getId()),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now()).sessionId(UUID.randomUUID())
        ));
        mockMvc.perform(post("/v1/assignments/{id}/attempts", overdueAssignment.getId())
                        .header("Idempotency-Key", clientIdemKey.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1));

        // Quản trị viên và giảng viên không được tạo lượt bài tập -> 403 FORBIDDEN
        mockMvc.perform(post("/v1/assignments/{id}/attempts", overdueAssignment.getId())
                        .with(tokenOf(UUID.randomUUID(), "admin@sis.hust.edu.vn", "Quản Trị", "ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/v1/assignments/{id}/attempts", overdueAssignment.getId())
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Giả lập lượt đã chạm effective_deadline và chạy AutoSubmitAssignmentsTask -> gọi submitAttempt sang M2
        LearningAttemptEntity activeAttempt = learningAttemptRepository.findById(attemptId).orElseThrow();
        Instant overdueDeadline = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        activeAttempt.setEffectiveDeadline(overdueDeadline);
        learningAttemptRepository.saveAndFlush(activeAttempt);

        when(attemptsApi.submitAttempt(attemptId)).thenReturn(ResponseEntity.accepted().build());
        int submitted = autoSubmitAssignmentsTask.processOverdueAssignments();

        assertThat(submitted).isEqualTo(1);
        verify(attemptsApi).submitAttempt(attemptId);
        LearningAttemptEntity afterSubmit = learningAttemptRepository.findById(attemptId).orElseThrow();
        assertThat(afterSubmit.getState()).isEqualTo(LearningAttemptState.SUBMITTED);
        assertThat(afterSubmit.getSubmittedAt()).isEqualTo(overdueDeadline);
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Điểm bài tập nhiều lượt nộp đúng hạn/nộp muộn trả về điểm cao nhất sau trừ phạt")
    void assignmentGrading_multipleAttemptsWithLatePenalty_returnsBestFinalScore_AC_L1_4() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID classId = createClassWithTwoStudents(instructorId, student1Id, student2Id, "IT3070-A2");

        UUID labId = UUID.randomUUID();
        Instant dueAt = Instant.now().minus(30, ChronoUnit.HOURS); // đã qua hạn 30 giờ, cho phép nộp muộn 3 ngày trừ 20%/ngày
        AssignmentEntity assignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "Bài tập có nộp muộn", null,
                dueAt, 3, LatePolicy.ALLOW_LATE, new BigDecimal("0.2000"), 3
        ));

        // Tạo 2 lượt cho sinh viên 1: lượt 1 nộp đúng hạn (70đ), lượt 2 nộp muộn 1 ngày (95đ -> 76đ)
        UUID attempt1Id = UUID.randomUUID();
        LearningAttemptEntity a1 = new LearningAttemptEntity(
                attempt1Id, UUID.randomUUID(), student1Id, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + assignment.getId(), assignment.getId(), labId, UUID.randomUUID(), 1
        );
        a1.setSubmittedAt(dueAt.minus(1, ChronoUnit.HOURS));
        learningAttemptRepository.saveAndFlush(a1);

        UUID attempt2Id = UUID.randomUUID();
        LearningAttemptEntity a2 = new LearningAttemptEntity(
                attempt2Id, UUID.randomUUID(), student1Id, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + assignment.getId(), assignment.getId(), labId, UUID.randomUUID(), 2
        );
        a2.setSubmittedAt(dueAt.plus(4, ChronoUnit.HOURS)); // muộn 4 giờ -> 1 ngày muộn
        learningAttemptRepository.saveAndFlush(a2);

        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attempt1Id.toString(), 1L, null, "application/json",
                Map.of("attemptId", attempt1Id.toString(), "score", 70, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));
        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attempt2Id.toString(), 1L, null, "application/json",
                Map.of("attemptId", attempt2Id.toString(), "score", 95, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));

        // Sinh viên xem danh sách bài tập: thấy điểm cao nhất 76.0, KHÔNG thấy thống kê lớp submittedStudentCount/totalStudentCount
        mockMvc.perform(get("/v1/classes/{classId}/assignments", classId)
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].usedAttempts").value(2))
                .andExpect(jsonPath("$[0].bestScore").value(76.0))
                .andExpect(jsonPath("$[0].submittedStudentCount").doesNotExist())
                .andExpect(jsonPath("$[0].totalStudentCount").doesNotExist());

        // Giảng viên xem danh sách bài tập: thấy đúng tiến độ nộp của lớp (1/2)
        mockMvc.perform(get("/v1/classes/{classId}/assignments", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].submittedStudentCount").value(1))
                .andExpect(jsonPath("$[0].totalStudentCount").value(2));
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Nộp tự động quá effective_deadline 30 giây không bị cộng dư 1 ngày phạt cho cả ALLOW_LATE và REJECT")
    void autoSubmit_doesNotAddExtraLateDay_AC_L1_4_BR_M3_04() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID classId = createClassWithTwoStudents(instructorId, student1Id, student2Id, "IT3070-A3");
        UUID labId = UUID.randomUUID();

        // 1) ALLOW_LATE: maxLateDays = 2, trừ 20%/ngày; effective_deadline = dueAt + 2 ngày = now - 30s
        Instant allowLateCutoff = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        Instant allowLateDue = allowLateCutoff.minus(2, ChronoUnit.DAYS);
        AssignmentEntity allowLateAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT ALLOW_LATE", null,
                allowLateDue, 2, LatePolicy.ALLOW_LATE, new BigDecimal("0.2000"), 2
        ));
        UUID allowLateAttemptId = UUID.randomUUID();
        LearningAttemptEntity aAllow = new LearningAttemptEntity(
                allowLateAttemptId, UUID.randomUUID(), student1Id, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + allowLateAssignment.getId(), allowLateAssignment.getId(), labId, UUID.randomUUID(), 1
        );
        aAllow.setEffectiveDeadline(allowLateCutoff);
        learningAttemptRepository.saveAndFlush(aAllow);

        // 2) REJECT: effective_deadline = dueAt = now - 30s
        Instant rejectDue = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        AssignmentEntity rejectAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT REJECT", null,
                rejectDue, 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));
        UUID rejectAttemptId = UUID.randomUUID();
        LearningAttemptEntity aReject = new LearningAttemptEntity(
                rejectAttemptId, UUID.randomUUID(), student2Id, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + rejectAssignment.getId(), rejectAssignment.getId(), labId, UUID.randomUUID(), 1
        );
        aReject.setEffectiveDeadline(rejectDue);
        learningAttemptRepository.saveAndFlush(aReject);

        when(attemptsApi.submitAttempt(any())).thenReturn(ResponseEntity.accepted().build());
        assertThat(autoSubmitAssignmentsTask.processOverdueAssignments()).isEqualTo(2);

        // M2 chấm 100 điểm cho cả 2 lượt -> ALLOW_LATE đúng 2 ngày muộn (60.00đ), REJECT đúng 0 ngày muộn (100.00đ)
        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), allowLateAttemptId.toString(), 1L, null, "application/json",
                Map.of("attemptId", allowLateAttemptId.toString(), "score", 100, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));
        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), rejectAttemptId.toString(), 1L, null, "application/json",
                Map.of("attemptId", rejectAttemptId.toString(), "score", 100, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));

        LearningAttemptEntity gradedAllow = learningAttemptRepository.findById(allowLateAttemptId).orElseThrow();
        assertThat(gradedAllow.getLateDays()).isEqualTo(2);
        assertThat(gradedAllow.getFinalScore()).isEqualByComparingTo("60.00");

        LearningAttemptEntity gradedReject = learningAttemptRepository.findById(rejectAttemptId).orElseThrow();
        assertThat(gradedReject.getLateDays()).isEqualTo(0);
        assertThat(gradedReject.getFinalScore()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("BR_M3_02 BR_M3_03: Lặp lại cùng Idempotency-Key giữ nguyên lượt đã chấm; dời dueAt chung muộn hơn gia hạn riêng lấy max(extended_due_at, due_at)")
    void idempotentRetryAndPostponedDueAt_BR_M3_02_BR_M3_03() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID classId = createClassWithTwoStudents(instructorId, student1Id, student2Id, "IT3070-A4");
        UUID labId = UUID.randomUUID();
        publishedLabRepository.save(new PublishedLabEntity(
                UUID.randomUUID(), labId, 1, "lab-idem", "Lab Idem", BigDecimal.valueOf(100), 2, "img", "small", Instant.now()
        ));

        Instant initialDue = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        AssignmentEntity assignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT Idem & Gia Hạn", null,
                initialDue, 3, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));

        // 1) Gửi cùng Idempotency-Key 2 lần (lượt đã được chấm sau lần 1) -> không ghi đè attempt_number/state/điểm
        UUID sameKey = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        Attempt m2Attempt = new Attempt(attemptId, labId, UUID.randomUUID(), student1Id,
                new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, "assignment:" + assignment.getId()),
                Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                List.of(), OffsetDateTime.now()).sessionId(UUID.randomUUID());
        when(attemptsApi.createAttempt(org.mockito.ArgumentMatchers.eq(sameKey), any()))
                .thenReturn(ResponseEntity.status(201).body(m2Attempt));

        mockMvc.perform(post("/v1/assignments/{id}/attempts", assignment.getId())
                        .header("Idempotency-Key", sameKey.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1));

        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attemptId.toString(), 1L, null, "application/json",
                Map.of("attemptId", attemptId.toString(), "score", 90, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));

        // Gửi lại cùng khóa -> vẫn trả attemptNumber = 1 và state = GRADED, CSDL giữ đúng 1 dòng với điểm 90.00
        mockMvc.perform(post("/v1/assignments/{id}/attempts", assignment.getId())
                        .header("Idempotency-Key", sameKey.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1))
                .andExpect(jsonPath("$.state").value("GRADED"));

        LearningAttemptEntity persisted = learningAttemptRepository.findById(attemptId).orElseThrow();
        assertThat(persisted.getAttemptNumber()).isEqualTo(1);
        assertThat(persisted.getState()).isEqualTo(LearningAttemptState.GRADED);
        assertThat(persisted.getFinalScore()).isEqualByComparingTo("90.00");

        // 2) Cấp gia hạn D+1 cho SV 1, sau đó GV dời hạn chung lên D+3 -> effectiveDueAt của SV 1 phải là D+3 (không bị sớm hơn lớp)
        Instant extDue = initialDue.plus(1, ChronoUnit.DAYS);
        mockMvc.perform(post("/v1/assignments/{id}/extensions", assignment.getId())
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "userId": "%s",
                                  "extendedDueAt": "%s",
                                  "reason": "Gia hạn ban đầu 1 ngày"
                                }
                                """, student1Id, extDue)))
                .andExpect(status().isOk());

        Instant postponedDue = initialDue.plus(3, ChronoUnit.DAYS);
        mockMvc.perform(patch("/v1/assignments/{id}", assignment.getId())
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "dueAt": "%s",
                                  "confirmCapacityWarning": true
                                }
                                """, postponedDue)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saved").value(true));

        MvcResult listRes = mockMvc.perform(get("/v1/classes/{classId}/assignments", classId)
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isOk())
                .andReturn();
        String effectiveDueStr = jsonMapper.readTree(listRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get(0).get("effectiveDueAt").asString();
        assertThat(Instant.parse(effectiveDueStr)).isEqualTo(postponedDue);
    }

    @Test
    @DisplayName("BR_M3_03 CR-DOC-03 mục 3.3: Gửi lại cùng Idempotency-Key ở lượt cuối cùng (maxAttempts=1) và sau finalCutoffAt vẫn trả 201 lượt cũ; khóa khác trả 409 ATTEMPT_LIMIT; bài khác trả 422 IDEMPOTENCY_KEY_REUSED")
    void idempotentRetryOnLastAttemptAndAfterCutoff_BR_M3_03() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID classId = createClassWithTwoStudents(instructorId, student1Id, student2Id, "IT3070-A5");
        UUID labId = UUID.randomUUID();

        AssignmentEntity oneAttemptAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT đúng 1 lượt", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 1, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));
        AssignmentEntity secondAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT thứ hai", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));

        UUID key1 = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        when(attemptsApi.createAttempt(org.mockito.ArgumentMatchers.eq(key1), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(attemptId, labId, UUID.randomUUID(), student1Id,
                        new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, "assignment:" + oneAttemptAssignment.getId()),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now()).sessionId(UUID.randomUUID())
        ));

        // Lần 1 (maxAttempts = 1): tạo mới 201
        mockMvc.perform(post("/v1/assignments/{id}/attempts", oneAttemptAssignment.getId())
                        .header("Idempotency-Key", key1.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1));

        // Lần 2 cùng Idempotency-Key khi đã hết lượt (maxAttempts = 1): vẫn trả 201 lượt cũ, KHÔNG bị 409 ATTEMPT_LIMIT
        mockMvc.perform(post("/v1/assignments/{id}/attempts", oneAttemptAssignment.getId())
                        .header("Idempotency-Key", key1.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1));

        // Gửi với Idempotency-Key mới khi maxAttempts = 1 -> bị chặn 409 ATTEMPT_LIMIT
        mockMvc.perform(post("/v1/assignments/{id}/attempts", oneAttemptAssignment.getId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTEMPT_LIMIT"));

        // Đẩy hạn bài tập vào quá khứ rồi gửi lại cùng key1 -> vẫn trả 201 lượt cũ, KHÔNG bị 409 ASSIGNMENT_CLOSED
        oneAttemptAssignment.setDueAt(Instant.now().minus(1, ChronoUnit.HOURS));
        assignmentRepository.saveAndFlush(oneAttemptAssignment);
        mockMvc.perform(post("/v1/assignments/{id}/attempts", oneAttemptAssignment.getId())
                        .header("Idempotency-Key", key1.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1));

        // Tái sử dụng key1 cho bài tập khác -> 422 IDEMPOTENCY_KEY_REUSED
        mockMvc.perform(post("/v1/assignments/{id}/attempts", secondAssignment.getId())
                        .header("Idempotency-Key", key1.toString())
                        .with(tokenOf(student1Id, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "STUDENT")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // M2 chỉ bị gọi đúng 1 lần duy nhất
        verify(attemptsApi, org.mockito.Mockito.times(1)).createAttempt(org.mockito.ArgumentMatchers.eq(key1), any());
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Sự kiện content.attempt.graded đến TRƯỚC AutoSubmitAssignmentsTask vẫn tính đúng số ngày muộn (ALLOW_LATE=2 ngày/60.00, REJECT=0 ngày/100.00)")
    void gradedEventBeforeAutoSubmit_clampsToEffectiveDeadline_AC_L1_4_BR_M3_04() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID student2Id = UUID.randomUUID();
        UUID classId = createClassWithTwoStudents(instructorId, student1Id, student2Id, "IT3070-A6");
        UUID labId = UUID.randomUUID();

        // 1) ALLOW_LATE: maxLateDays = 2, 20%/ngày; effective_deadline = dueAt + 2 ngày = now - 30s
        Instant allowLateCutoff = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        AssignmentEntity allowLateAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT ALLOW_LATE chấm trước quét", null,
                allowLateCutoff.minus(2, ChronoUnit.DAYS), 2, LatePolicy.ALLOW_LATE, new BigDecimal("0.2000"), 2
        ));
        UUID allowLateAttemptId = UUID.randomUUID();
        LearningAttemptEntity aAllow = new LearningAttemptEntity(
                allowLateAttemptId, UUID.randomUUID(), student1Id, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + allowLateAssignment.getId(), allowLateAssignment.getId(), labId, UUID.randomUUID(), 1
        );
        aAllow.setEffectiveDeadline(allowLateCutoff);
        learningAttemptRepository.saveAndFlush(aAllow);

        // 2) REJECT: effective_deadline = dueAt = now - 30s
        Instant rejectDue = Instant.now().minusSeconds(30).truncatedTo(ChronoUnit.MILLIS);
        AssignmentEntity rejectAssignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "BT REJECT chấm trước quét", null,
                rejectDue, 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));
        UUID rejectAttemptId = UUID.randomUUID();
        LearningAttemptEntity aReject = new LearningAttemptEntity(
                rejectAttemptId, UUID.randomUUID(), student2Id, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + rejectAssignment.getId(), rejectAssignment.getId(), labId, UUID.randomUUID(), 1
        );
        aReject.setEffectiveDeadline(rejectDue);
        learningAttemptRepository.saveAndFlush(aReject);

        // Gửi sự kiện content.attempt.graded TRƯỚC khi AutoSubmitAssignmentsTask chạy (gradedAt sau effective_deadline)
        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), allowLateAttemptId.toString(), 1L, null, "application/json",
                Map.of("attemptId", allowLateAttemptId.toString(), "score", 100, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));
        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), rejectAttemptId.toString(), 1L, null, "application/json",
                Map.of("attemptId", rejectAttemptId.toString(), "score", 100, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        ));

        // Tác vụ quét chạy sau đó không còn lượt nào cần nộp
        assertThat(autoSubmitAssignmentsTask.processOverdueAssignments()).isEqualTo(0);

        LearningAttemptEntity gradedAllow = learningAttemptRepository.findById(allowLateAttemptId).orElseThrow();
        assertThat(gradedAllow.getState()).isEqualTo(LearningAttemptState.GRADED);
        assertThat(gradedAllow.getLateDays()).isEqualTo(2);
        assertThat(gradedAllow.getFinalScore()).isEqualByComparingTo("60.00");

        LearningAttemptEntity gradedReject = learningAttemptRepository.findById(rejectAttemptId).orElseThrow();
        assertThat(gradedReject.getState()).isEqualTo(LearningAttemptState.GRADED);
        assertThat(gradedReject.getLateDays()).isEqualTo(0);
        assertThat(gradedReject.getFinalScore()).isEqualByComparingTo("100.00");
    }
}
