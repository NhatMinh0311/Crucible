package dev.crucible.learning.api;

import dev.crucible.learning.application.AssignmentService;
import dev.crucible.learning.application.NotificationService;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.GetCapacity200Response;
import dev.crucible.learning.infrastructure.runtime.generated.model.Profile;
import dev.crucible.learning.infrastructure.security.UserContext;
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
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class AssignmentControllerTest {

    private MockMvc mockMvc;

    @Mock
    private ClassRepository classRepository;
    @Mock
    private ClassMemberRepository classMemberRepository;
    @Mock
    private AssignmentRepository assignmentRepository;
    @Mock
    private AssignmentExtensionRepository assignmentExtensionRepository;
    @Mock
    private LearningAttemptRepository learningAttemptRepository;
    @Mock
    private PublishedLabRepository publishedLabRepository;
    @Mock
    private CapacityApi capacityApi;
    @Mock
    private AttemptsApi attemptsApi;
    @Mock
    private LabsApi labsApi;
    @Mock
    private NotificationService notificationService;
    @Mock
    private UserContext userContext;

    private final UUID userId = UUID.randomUUID();
    private final UUID classId = UUID.randomUUID();
    private ClassEntity sampleClazz;

    @BeforeEach
    void setUp() {
        AssignmentService service = new AssignmentService(
                classRepository,
                classMemberRepository,
                assignmentRepository,
                assignmentExtensionRepository,
                learningAttemptRepository,
                publishedLabRepository,
                capacityApi,
                attemptsApi,
                labsApi,
                notificationService,
                3,
                0.5
        );
        AssignmentController controller = new AssignmentController(service, userContext);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        sampleClazz = new ClassEntity("IT4060", "Hệ điều hành", "2026.1", userId, 1200, 10);
        sampleClazz.setId(classId);
    }

    @Test
    @DisplayName("GET /v1/classes/{classId}/assignments trả 404 NOT_FOUND cho người ngoài lớp (CR-DOC-03 mục 3.2)")
    void listAssignments_outsider_returns404() throws Exception {
        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/classes/{classId}/assignments", classId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Không tìm thấy lớp học"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("GET /v1/classes/{classId}/assignments ẩn extensions, submittedStudentCount và totalStudentCount với sinh viên")
    void listAssignments_student_hidesExtensionsAndClassStats() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT 1", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.of(student));
        when(assignmentRepository.findByClassIdOrderByDueAtAscCreatedAtAsc(classId)).thenReturn(List.of(assignment));
        when(publishedLabRepository.findByLabIdInOrderByVersionDesc(any())).thenReturn(List.of());
        when(assignmentExtensionRepository.findByAssignmentIdIn(any())).thenReturn(List.of());
        when(learningAttemptRepository.findByContextTypeAndContextIdIn(eq(AttemptContextType.ASSIGNMENT), any())).thenReturn(List.of());
        when(classMemberRepository.findByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(List.of(student));

        mockMvc.perform(get("/v1/classes/{classId}/assignments", classId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].extensions").doesNotExist())
                .andExpect(jsonPath("$[0].submittedStudentCount").doesNotExist())
                .andExpect(jsonPath("$[0].totalStudentCount").doesNotExist());
    }

    @Test
    @DisplayName("POST /v1/classes/{classId}/assignments trả 403 FORBIDDEN khi trợ giảng gọi tạo bài tập")
    void createAssignment_teachingAssistant_returns403() throws Exception {
        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        ClassMemberEntity ta = new ClassMemberEntity(sampleClazz, userId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn");
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.of(ta));

        String futureDue = Instant.now().plus(5, ChronoUnit.DAYS).toString();
        String payload = String.format("""
                {
                  "labId": "%s",
                  "title": "Bài tập 1",
                  "dueAt": "%s",
                  "maxAttempts": 2,
                  "latePolicy": "REJECT"
                }
                """, UUID.randomUUID(), futureDue);

        mockMvc.perform(post("/v1/classes/{classId}/assignments", classId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("AC_L1_6 BR_M3_06: POST /v1/classes/{classId}/assignments trả 202 Accepted kèm capacityWarning khi vượt sức chứa và chưa xác nhận")
    void createAssignment_exceedsCapacityWithoutConfirm_returns202_AC_L1_6() throws Exception {
        UUID labId = UUID.randomUUID();
        ClassMemberEntity instructor = new ClassMemberEntity(sampleClazz, userId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.of(instructor));
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(labId)).thenReturn(Optional.of(
                new PublishedLabEntity(UUID.randomUUID(), labId, 1, "nginx", "Nginx", BigDecimal.valueOf(100), 3, "img", "small", Instant.now())
        ));
        when(classMemberRepository.countByClazzIdAndRole(classId, ClassRole.STUDENT)).thenReturn(40L);
        when(assignmentRepository.findWithOverlappingPeakWindow(any(), any())).thenReturn(List.of());
        when(capacityApi.getCapacity(any(), any(), any())).thenReturn(ResponseEntity.ok(
                new GetCapacity200Response(Profile.SMALL, 30, 15, 15)
        ));

        String futureDue = Instant.now().plus(3, ChronoUnit.DAYS).toString();
        String payload = String.format("""
                {
                  "labId": "%s",
                  "title": "Bài tập tải cao",
                  "dueAt": "%s",
                  "maxAttempts": 2,
                  "latePolicy": "REJECT"
                }
                """, labId, futureDue);

        mockMvc.perform(post("/v1/classes/{classId}/assignments", classId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.saved").value(false))
                .andExpect(jsonPath("$.capacityWarning.estimatedSessions").value(20))
                .andExpect(jsonPath("$.capacityWarning.availableSlots").value(15))
                .andExpect(jsonPath("$.capacityWarning.exceedsClusterCapacity").value(true))
                .andExpect(jsonPath("$.capacityWarning.exceedsClassLimit").value(true));
    }

    @Test
    @DisplayName("AC_L1_2 BR_M3_02: POST /v1/assignments/{id}/attempts trả 409 ASSIGNMENT_CLOSED khi quá hạn")
    void startAttempt_pastDue_returns409AssignmentClosed_AC_L1_2() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        AssignmentEntity assignment = new AssignmentEntity(
                classId, UUID.randomUUID(), null, "BT quá hạn", null,
                Instant.now().minus(1, ChronoUnit.HOURS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(assignmentExtensionRepository.findByAssignmentIdAndUserId(assignmentId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ASSIGNMENT_CLOSED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("BR_M3_02: POST /v1/assignments/{id}/attempts trả 403 FORBIDDEN cho ADMIN")
    void startAttempt_admin_returns403_BR_M3_02() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        AssignmentEntity assignment = new AssignmentEntity(
                classId, UUID.randomUUID(), null, "BT 1", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("POST /v1/classes/{classId}/assignments trả 422 VALIDATION_FAILED khi labId không tồn tại trên M2 (404)")
    void createAssignment_nonExistentLab_returns422() throws Exception {
        UUID missingLabId = UUID.randomUUID();
        ClassMemberEntity instructor = new ClassMemberEntity(sampleClazz, userId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.of(instructor));
        when(publishedLabRepository.findFirstByLabIdOrderByVersionDesc(missingLabId)).thenReturn(Optional.empty());
        when(labsApi.getLabSummary(missingLabId)).thenThrow(new RestClientResponseException(
                "Not Found", 404, "Not Found", HttpHeaders.EMPTY,
                "{\"code\":\"NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8
        ));

        String futureDue = Instant.now().plus(3, ChronoUnit.DAYS).toString();
        String payload = String.format("""
                {
                  "labId": "%s",
                  "title": "Bài tập sai lab",
                  "dueAt": "%s",
                  "maxAttempts": 2,
                  "latePolicy": "REJECT"
                }
                """, missingLabId, futureDue);

        mockMvc.perform(post("/v1/classes/{classId}/assignments", classId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("POST /v1/assignments/{id}/attempts chuyển tiếp Idempotency-Key sang M2 createAttempt")
    void startAttempt_forwardsIdempotencyKey() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID clientKey = UUID.randomUUID();
        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT hợp lệ", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(assignmentExtensionRepository.findByAssignmentIdAndUserId(assignmentId, userId)).thenReturn(Optional.empty());
        when(learningAttemptRepository.countByContextTypeAndContextIdAndUserId(AttemptContextType.ASSIGNMENT, assignmentId, userId)).thenReturn(0);
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.ASSIGNMENT, assignmentId, userId)).thenReturn(0);
        when(attemptsApi.createAttempt(eq(clientKey), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(attemptId, labId, UUID.randomUUID(), userId,
                        new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, "assignment:" + assignmentId),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now())
        ));
        when(learningAttemptRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId)
                        .header("Idempotency-Key", clientKey.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()));

        verify(attemptsApi).createAttempt(eq(clientKey), any());
    }

    @Test
    @DisplayName("POST /v1/assignments/{id}/attempts trả 500 INTERNAL khi M2 lỗi không có trường code hoặc thiếu attemptId")
    void startAttempt_m2ErrorWithoutCodeOrMissingId_returns500Internal() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT lỗi M2", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(assignmentExtensionRepository.findByAssignmentIdAndUserId(assignmentId, userId)).thenReturn(Optional.empty());
        when(learningAttemptRepository.countByContextTypeAndContextIdAndUserId(AttemptContextType.ASSIGNMENT, assignmentId, userId)).thenReturn(0);
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.ASSIGNMENT, assignmentId, userId)).thenReturn(0);

        // 409 từ M2 không có code -> không đoán thành SESSION_LIMIT, trả 500 INTERNAL
        when(attemptsApi.createAttempt(any(), any())).thenThrow(new RestClientResponseException(
                "Conflict", 409, "Conflict", HttpHeaders.EMPTY,
                "{\"detail\":\"unknown conflict\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8
        ));
        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL"));

        // Phản hồi M2 thiếu id -> trả 500 INTERNAL thay vì sinh UUID giả
        Attempt missingIdAttempt = new Attempt();
        org.mockito.Mockito.doReturn(ResponseEntity.status(201).body(missingIdAttempt))
                .when(attemptsApi).createAttempt(any(), any());
        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL"));
    }

    @Test
    @DisplayName("BR_M3_03 CR-DOC-03 mục 3.3: Gửi lại cùng Idempotency-Key trả nguyên lượt cũ, không tạo mới hay ghi đè")
    void startAttempt_idempotentRetry_returnsExistingWithoutOverwriting_BR_M3_03() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID existingAttemptId = UUID.randomUUID();
        UUID clientKey = UUID.randomUUID();
        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT lặp khóa", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 3, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        LearningAttemptEntity existing = new LearningAttemptEntity(
                existingAttemptId, UUID.randomUUID(), userId, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + assignmentId, assignmentId, labId, UUID.randomUUID(), 1
        );
        existing.setState(LearningAttemptState.GRADED);
        existing.setFinalScore(new BigDecimal("88.00"));
        existing.setEffectiveDeadline(assignment.getDueAt());

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(assignmentExtensionRepository.findByAssignmentIdAndUserId(assignmentId, userId)).thenReturn(Optional.empty());
        when(learningAttemptRepository.countByContextTypeAndContextIdAndUserId(AttemptContextType.ASSIGNMENT, assignmentId, userId)).thenReturn(1);
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.ASSIGNMENT, assignmentId, userId)).thenReturn(1);
        when(attemptsApi.createAttempt(eq(clientKey), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(existingAttemptId, labId, existing.getVersionId(), userId,
                        new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, "assignment:" + assignmentId),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now())
        ));
        when(learningAttemptRepository.findById(existingAttemptId)).thenReturn(Optional.of(existing));

        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId)
                        .header("Idempotency-Key", clientKey.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(existingAttemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1))
                .andExpect(jsonPath("$.state").value("GRADED"));

        verify(learningAttemptRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("BR_M3_03 CR-DOC-03 mục 3.3: Gửi lại cùng Idempotency-Key khi maxAttempts=1 hoặc sau hạn cuối trả nguyên lượt đã lưu; tái sử dụng cho bài khác trả 422 IDEMPOTENCY_KEY_REUSED")
    void startAttempt_idempotencyKeyLookupBeforeLimitAndDeadline_BR_M3_03() throws Exception {
        UUID assignmentId = UUID.randomUUID();
        UUID otherAssignmentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID existingAttemptId = UUID.randomUUID();
        UUID clientKey = UUID.randomUUID();

        // Bài tập maxAttempts = 1 và đã quá hạn nộp
        AssignmentEntity assignment = new AssignmentEntity(
                classId, labId, null, "BT 1 lượt", null,
                Instant.now().minus(1, ChronoUnit.HOURS), 1, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        assignment.setId(assignmentId);
        AssignmentEntity otherAssignment = new AssignmentEntity(
                classId, labId, null, "BT khác", null,
                Instant.now().plus(2, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        );
        otherAssignment.setId(otherAssignmentId);
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");

        LearningAttemptEntity existing = new LearningAttemptEntity(
                existingAttemptId, UUID.randomUUID(), userId, classId,
                AttemptContextType.ASSIGNMENT, "assignment:" + assignmentId, assignmentId, labId, UUID.randomUUID(), 1
        );
        existing.setIdempotencyKey(clientKey);
        existing.setEffectiveDeadline(assignment.getDueAt());

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(assignmentRepository.findById(assignmentId)).thenReturn(Optional.of(assignment));
        when(assignmentRepository.findById(otherAssignmentId)).thenReturn(Optional.of(otherAssignment));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(learningAttemptRepository.findByUserIdAndIdempotencyKey(userId, clientKey)).thenReturn(Optional.of(existing));

        // 1) Gửi lại cùng khóa cho đúng bài tập dù maxAttempts=1 và đã quá hạn -> 201 trả đúng lượt cũ, không gọi M2
        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", assignmentId)
                        .header("Idempotency-Key", clientKey.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(existingAttemptId.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1));
        verify(attemptsApi, never()).createAttempt(any(), any());

        // 2) Tái sử dụng cùng Idempotency-Key cho bài tập khác -> 422 IDEMPOTENCY_KEY_REUSED
        mockMvc.perform(post("/v1/assignments/{assignmentId}/attempts", otherAssignmentId)
                        .header("Idempotency-Key", clientKey.toString()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }
}
