package dev.crucible.learning.api;

import dev.crucible.learning.application.LearningPathService;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class LearningPathControllerTest {

    private MockMvc mockMvc;

    @Mock
    private ClassRepository classRepository;

    @Mock
    private ClassMemberRepository classMemberRepository;

    @Mock
    private LearningPathRepository learningPathRepository;

    @Mock
    private LearningPathItemRepository learningPathItemRepository;

    @Mock
    private LearningAttemptRepository learningAttemptRepository;

    @Mock
    private PublishedLabRepository publishedLabRepository;

    @Mock
    private AttemptsApi attemptsApi;

    @Mock
    private LabsApi labsApi;

    @Mock
    private UserContext userContext;

    private final UUID userId = UUID.randomUUID();
    private final UUID classId = UUID.randomUUID();
    private ClassEntity sampleClazz;

    @BeforeEach
    void setUp() {
        LearningPathService service = new LearningPathService(
                classRepository,
                classMemberRepository,
                learningPathRepository,
                learningPathItemRepository,
                learningAttemptRepository,
                publishedLabRepository,
                attemptsApi,
                labsApi
        );
        LearningPathController controller = new LearningPathController(service, userContext);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        sampleClazz = new ClassEntity("IT4060", "Hệ điều hành", "2026.1", userId, 1200, 30);
        sampleClazz.setId(classId);
    }

    @Test
    @DisplayName("GET /v1/classes/{classId}/learning-paths trả 404 NOT_FOUND khi người ngoài lớp truy cập")
    void getClassLearningPath_outsider_returns404() throws Exception {
        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(get("/v1/classes/{classId}/learning-paths", classId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("PUT /v1/classes/{classId}/learning-paths trả 403 FORBIDDEN khi sinh viên hoặc trợ giảng gọi sửa lộ trình")
    void putClassLearningPath_nonInstructor_returns403() throws Exception {
        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        ClassMemberEntity ta = new ClassMemberEntity(sampleClazz, userId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn");
        when(classMemberRepository.findByClazzIdAndUserId(classId, userId)).thenReturn(Optional.of(ta));

        String payload = """
                {
                  "title": "Lộ trình mới",
                  "items": []
                }
                """;

        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("AC_L1_1: POST /v1/learning-path-items/{itemId}/attempts trả 403 PREREQUISITE_NOT_MET khi chưa đạt bài tiên quyết")
    void startAttempt_prerequisiteNotMet_returns403_AC_L1_1() throws Exception {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, UUID.randomUUID(), 1, BigDecimal.valueOf(70), null);
        LearningPathItemEntity item2 = new LearningPathItemEntity(path, UUID.randomUUID(), 2, BigDecimal.valueOf(80), item1.getId());

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(learningPathItemRepository.findById(item2.getId())).thenReturn(Optional.of(item2));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(learningAttemptRepository.findByContextTypeAndContextIdAndUserId(AttemptContextType.PRACTICE, item1.getId(), userId))
                .thenReturn(List.of());

        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item2.getId()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PREREQUISITE_NOT_MET"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("AC_L1_1: POST /v1/learning-path-items/{itemId}/attempts trả 201 CREATED khi đủ điều kiện")
    void startAttempt_unlocked_returns201_AC_L1_1() throws Exception {
        UUID labId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, labId, 1, BigDecimal.valueOf(70), null);

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);
        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        ClassMemberEntity student = new ClassMemberEntity(sampleClazz, userId, ClassRole.STUDENT, "20220001", "SV", "sv@hust.edu.vn");
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.of(student));
        when(learningAttemptRepository.findMaxAttemptNumber(AttemptContextType.PRACTICE, item1.getId(), userId))
                .thenReturn(0);

        Attempt m2Attempt = new Attempt(
                attemptId, labId, UUID.randomUUID(), userId,
                new AttemptContext(AttemptContext.TypeEnum.PRACTICE, "track:" + item1.getId()),
                Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100), List.of(), OffsetDateTime.now()
        ).sessionId(sessionId);

        UUID clientIdemKey = UUID.randomUUID();
        when(attemptsApi.createAttempt(org.mockito.ArgumentMatchers.eq(clientIdemKey), any()))
                .thenReturn(ResponseEntity.status(201).body(m2Attempt));
        when(learningAttemptRepository.save(any(LearningAttemptEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1.getId())
                        .header("Idempotency-Key", clientIdemKey.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attemptId.toString()))
                .andExpect(jsonPath("$.sessionId").value(sessionId.toString()))
                .andExpect(jsonPath("$.state").value("ACTIVE"));
    }

    @Test
    @DisplayName("BR_M3_01: Quản trị viên (ADMIN) gọi POST /v1/learning-path-items/{itemId}/attempts nhận 403 FORBIDDEN")
    void startAttempt_admin_returns403_BR_M3_01() throws Exception {
        LearningPathEntity path = new LearningPathEntity(classId, "Lộ trình", null);
        LearningPathItemEntity item1 = new LearningPathItemEntity(path, UUID.randomUUID(), 1, BigDecimal.ZERO, null);

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);
        when(learningPathItemRepository.findById(item1.getId())).thenReturn(Optional.of(item1));
        when(classRepository.findById(classId)).thenReturn(Optional.of(sampleClazz));
        when(classMemberRepository.findByClazzIdAndUserIdForUpdate(classId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1.getId()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }
}
