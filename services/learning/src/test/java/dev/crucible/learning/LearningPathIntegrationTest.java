package dev.crucible.learning;

import dev.crucible.learning.application.ContentEventHandlerService;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptCreate;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.ClassRepository;
import dev.crucible.learning.infrastructure.persistence.LearningAttemptRepository;
import dev.crucible.learning.infrastructure.persistence.LearningPathRepository;
import dev.crucible.learning.infrastructure.persistence.PublishedLabRepository;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.QuotaAccount;
import dev.crucible.platform.events.EventEnvelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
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
 * Kiểm thử tích hợp cho Lộ trình luyện tập (Issue #41, L02, AC-L1.1, BR-M3.01) với PostgreSQL 18.6
 * và RabbitMQ 4.3 (Testcontainers): đồng bộ sự kiện M2 qua RabbitMQ và InboxGuard, bảo toàn tiến độ
 * khi cập nhật/đổi thứ tự lộ trình, chặn 403 PREREQUISITE_NOT_MET, 404 NOT_FOUND cho người ngoài lớp,
 * 403 FORBIDDEN cho giảng viên/trợ giảng, và xử lý lỗi M2/đầu vào chuẩn RFC 9457 kèm W3C traceparent.
 */
@SpringBootTest(properties = "crucible.events.relay-interval=1h")
@Import(TestcontainersConfiguration.class)
class LearningPathIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ClassRepository classRepository;

    @Autowired
    private ClassMemberRepository classMemberRepository;

    @Autowired
    private LearningPathRepository learningPathRepository;

    @Autowired
    private LearningAttemptRepository learningAttemptRepository;

    @Autowired
    private PublishedLabRepository publishedLabRepository;

    @Autowired
    private ContentEventHandlerService contentEventHandlerService;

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
        learningPathRepository.deleteAll();
        publishedLabRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, attemptsApi, labsApi);

        QuotaAccount instructorAccount = new QuotaAccount(
                "instructor:default", 6000, 100, 120, 2, OffsetDateTime.now()
        ).allocatedWeeklyMinutes(1200);
        when(quotaApi.getQuotaAccount(any())).thenReturn(ResponseEntity.ok(instructorAccount));
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor tokenOf(
            UUID userId, String email, String name, String locale, String... roles) {
        GrantedAuthority[] authorities = java.util.Arrays.stream(roles)
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toArray(GrantedAuthority[]::new);
        return jwt()
                .jwt(j -> {
                    j.subject(userId.toString());
                    if (email != null) j.claim("email", email);
                    if (name != null) j.claim("name", name);
                    if (locale != null) j.claim("locale", locale);
                    j.claim("realm_access", Map.of("roles", List.of(roles)));
                })
                .authorities(authorities);
    }

    private UUID createClassWithStudentAndTa(UUID instructorId,
                                             UUID studentId,
                                             UUID taId,
                                             String code) throws Exception {
        String createBody = String.format("""
                {
                  "code": "%s",
                  "name": "Hệ điều hành Linux",
                  "semester": "2026.1",
                  "weeklyMinutes": 1200,
                  "maxConcurrentSessions": 30
                }
                """, code);
        MvcResult createRes = mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andReturn();
        UUID classId = UUID.fromString(
                jsonMapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("id").asString()
        );

        MockMultipartFile csvFile = new MockMultipartFile(
                "file", "students.csv", "text/csv",
                "student_id,full_name,email\n20220001,Sinh Viên Một,sv1@sis.hust.edu.vn\n"
                        .getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(csvFile)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk());

        mockMvc.perform(post("/v1/classes/{classId}/staff", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "ta@sis.hust.edu.vn",
                                  "fullName": "Trợ Giảng",
                                  "role": "TEACHING_ASSISTANT"
                                }
                                """))
                .andExpect(status().isCreated());

        // Tự gắn user_id cho sinh viên và trợ giảng thông qua UserAutoEnrollFilter
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(taId, "ta@sis.hust.edu.vn", "Trợ Giảng", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk());

        return classId;
    }

    private void awaitCondition(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    @DisplayName("AC_L1_1 BR_M3_01 SC-001 SC-002: Luồng đầu cuối RabbitMQ content.lab.published -> tạo lộ trình -> chặn tiên quyết -> content.attempt.graded mở khóa bài sau")
    void endToEnd_rabbitMqEventsAndPrerequisiteUnlock_AC_L1_1() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID taId = UUID.randomUUID();
        UUID classId = createClassWithStudentAndTa(instructorId, studentId, taId, "IT3070-LP1");

        UUID lab1Id = UUID.randomUUID();
        UUID lab1VerId = UUID.randomUUID();
        UUID lab2Id = UUID.randomUUID();
        UUID lab2VerId = UUID.randomUUID();

        // 1. M2 phát sự kiện content.lab.published lên RabbitMQ -> M3 tự đồng bộ vào bảng published_labs
        EventEnvelope<Map<String, Object>> lab1Event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.lab.published",
                OffsetDateTime.now(), lab1Id.toString(), 1L, null, "application/json",
                Map.of(
                        "labId", lab1Id.toString(),
                        "versionId", lab1VerId.toString(),
                        "version", 1,
                        "slug", "linux-user-nginx",
                        "title", "Bài 1: Người dùng và Nginx",
                        "maxScore", 100,
                        "stepCount", 4,
                        "image", "ubuntu-nginx:1.0.0",
                        "profile", "small"
                )
        );
        EventEnvelope<Map<String, Object>> lab2Event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.lab.published",
                OffsetDateTime.now(), lab2Id.toString(), 1L, null, "application/json",
                Map.of(
                        "labId", lab2Id.toString(),
                        "versionId", lab2VerId.toString(),
                        "version", 1,
                        "slug", "harden-server",
                        "title", "Bài 2: Gia cố máy chủ",
                        "maxScore", 100,
                        "stepCount", 5,
                        "image", "ubuntu-base:1.0.0",
                        "profile", "small"
                )
        );
        rabbitTemplate.convertAndSend(crucibleEventsExchange.getName(), "content.lab.published",
                jsonMapper.writeValueAsString(lab1Event));
        rabbitTemplate.convertAndSend(crucibleEventsExchange.getName(), "content.lab.published",
                jsonMapper.writeValueAsString(lab2Event));

        awaitCondition(() -> publishedLabRepository.findById(lab1VerId).isPresent()
                && publishedLabRepository.findById(lab2VerId).isPresent());

        mockMvc.perform(get("/v1/published-labs")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // 2. Giảng viên tạo lộ trình 2 chặng: Bài 1 (ngưỡng 70) -> Bài 2 (ngưỡng 80)
        String savePathBody = String.format("""
                {
                  "title": "Lộ trình Linux",
                  "description": "Hoàn thành tuần tự",
                  "items": [
                    { "labId": "%s", "minScore": 70 },
                    { "labId": "%s", "minScore": 80 }
                  ]
                }
                """, lab1Id, lab2Id);
        MvcResult saveRes = mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(savePathBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].labTitle").value("Bài 1: Người dùng và Nginx"))
                .andExpect(jsonPath("$.items[1].labTitle").value("Bài 2: Gia cố máy chủ"))
                .andReturn();
        JsonNode savedPathJson = jsonMapper.readTree(saveRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        UUID item1Id = UUID.fromString(savedPathJson.get("items").get(0).get("id").asString());
        UUID item2Id = UUID.fromString(savedPathJson.get("items").get(1).get("id").asString());

        // 3. Sinh viên thử mở Bài 2 khi chưa đạt Bài 1 -> 403 PREREQUISITE_NOT_MET kèm traceId theo traceparent
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item2Id)
                        .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PREREQUISITE_NOT_MET"))
                .andExpect(jsonPath("$.traceId").value(traceId));

        // 4. Sinh viên bắt đầu lượt 1 trên Bài 1 -> 201 CREATED
        UUID attempt1Id = UUID.randomUUID();
        UUID session1Id = UUID.randomUUID();
        when(attemptsApi.createAttempt(any(), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(attempt1Id, lab1Id, lab1VerId, studentId,
                        new AttemptContext(AttemptContext.TypeEnum.PRACTICE, "track:" + item1Id),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now()).sessionId(session1Id)
        ));

        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attempt1Id.toString()))
                .andExpect(jsonPath("$.attemptNumber").value(1))
                .andExpect(jsonPath("$.state").value("ACTIVE"));

        ArgumentCaptor<AttemptCreate> createCaptor = ArgumentCaptor.forClass(AttemptCreate.class);
        verify(attemptsApi).createAttempt(any(), createCaptor.capture());
        assertThat(createCaptor.getValue().getContext().getType()).isEqualTo(AttemptContext.TypeEnum.PRACTICE);
        assertThat(createCaptor.getValue().getContext().getRef()).isEqualTo("track:" + item1Id);
        assertThat(createCaptor.getValue().getQuotaAccountRef()).isEqualTo("class:" + classId);
        assertThat(createCaptor.getValue().getHintsEnabled()).isTrue();
        assertThat(createCaptor.getValue().getCheckFeedback()).isEqualTo(AttemptCreate.CheckFeedbackEnum.FULL);

        // 5. Nhận sự kiện content.attempt.graded qua RabbitMQ với điểm 80 (>= 70) -> mở khóa Bài 2
        EventEnvelope<Map<String, Object>> graded1Event = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attempt1Id.toString(), 2L, null, "application/json",
                Map.of(
                        "attemptId", attempt1Id.toString(),
                        "userId", studentId.toString(),
                        "context", Map.of("type", "PRACTICE", "ref", "track:" + item1Id),
                        "labId", lab1Id.toString(),
                        "versionId", lab1VerId.toString(),
                        "score", 80,
                        "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(),
                        "adjusted", false
                )
        );
        rabbitTemplate.convertAndSend(crucibleEventsExchange.getName(), "content.attempt.graded",
                jsonMapper.writeValueAsString(graded1Event));

        awaitCondition(() -> learningAttemptRepository.findById(attempt1Id)
                .map(a -> a.getState() == LearningAttemptState.GRADED)
                .orElse(false));

        // Kiểm tra trùng lặp và sequence cũ hơn bị InboxGuard loại bỏ
        assertThat(contentEventHandlerService.handleEvent(graded1Event)).isFalse();
        EventEnvelope<Map<String, Object>> olderEvent = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attempt1Id.toString(), 1L, null, "application/json",
                Map.of("attemptId", attempt1Id.toString(), "score", 10, "maxScore", 100)
        );
        assertThat(contentEventHandlerService.handleEvent(olderEvent)).isFalse();
        assertThat(learningAttemptRepository.findById(attempt1Id).orElseThrow().getFinalScore())
                .isEqualByComparingTo("80");

        // 6. Sinh viên làm lượt 2 trên Bài 1 nhưng chỉ đạt 40 điểm -> điểm cao nhất vẫn 80, Bài 2 vẫn mở khóa
        UUID attempt1bId = UUID.randomUUID();
        when(attemptsApi.createAttempt(any(), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(attempt1bId, lab1Id, lab1VerId, studentId,
                        new AttemptContext(AttemptContext.TypeEnum.PRACTICE, "track:" + item1Id),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now())
        ));
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptNumber").value(2));

        EventEnvelope<Map<String, Object>> graded1bEvent = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.graded",
                OffsetDateTime.now(), attempt1bId.toString(), 1L, null, "application/json",
                Map.of("attemptId", attempt1bId.toString(), "score", 40, "maxScore", 100,
                        "gradedAt", OffsetDateTime.now().toString(), "adjusted", false)
        );
        assertThat(contentEventHandlerService.handleEvent(graded1bEvent)).isTrue();

        // 7. Sinh viên xem lộ trình: thấy điểm/trạng thái của mình và Bài 2 mở khóa, KHÔNG thấy completedStudentCount/totalStudentCount (#7)
        mockMvc.perform(get("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].completed").value(true))
                .andExpect(jsonPath("$.items[0].bestScore").value(80.0))
                .andExpect(jsonPath("$.items[0].attemptCount").value(2))
                .andExpect(jsonPath("$.items[0].completedStudentCount").doesNotExist())
                .andExpect(jsonPath("$.items[0].totalStudentCount").doesNotExist())
                .andExpect(jsonPath("$.items[1].unlocked").value(true));

        // Trợ giảng xem lộ trình: thấy đúng tiến độ lớp 1/1
        mockMvc.perform(get("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(taId, "ta@sis.hust.edu.vn", "Trợ Giảng", "vi", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].completedStudentCount").value(1))
                .andExpect(jsonPath("$.items[0].totalStudentCount").value(1));

        // 8. Sinh viên bắt đầu Bài 2 thành công (chuyển tiếp Idempotency-Key #4) -> 201 CREATED
        UUID attempt2Id = UUID.randomUUID();
        UUID clientIdemKey = UUID.randomUUID();
        when(attemptsApi.createAttempt(org.mockito.ArgumentMatchers.eq(clientIdemKey), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(attempt2Id, lab2Id, lab2VerId, studentId,
                        new AttemptContext(AttemptContext.TypeEnum.PRACTICE, "track:" + item2Id),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                        List.of(), OffsetDateTime.now())
        ));
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item2Id)
                        .header("Idempotency-Key", clientIdemKey.toString())
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attempt2Id.toString()));

        // Kiểm tra step-checked lặp cùng stepId trên PostgreSQL JSONB không tăng stepsPassed sai (#1)
        for (long seq = 1; seq <= 3; seq++) {
            EventEnvelope<Map<String, Object>> repeatedStep = new EventEnvelope<>(
                    "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                    OffsetDateTime.now(), attempt2Id.toString(), seq, null, "application/json",
                    Map.of("attemptId", attempt2Id.toString(), "stepId", "createUser", "passed", true, "score", 25, "trigger", "PERIODIC")
            );
            assertThat(contentEventHandlerService.handleEvent(repeatedStep)).isTrue();
        }
        assertThat(learningAttemptRepository.findById(attempt2Id).orElseThrow().getStepsPassed()).isEqualTo(1);
        EventEnvelope<Map<String, Object>> failedAgainStep = new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.step-checked",
                OffsetDateTime.now(), attempt2Id.toString(), 4L, null, "application/json",
                Map.of("attemptId", attempt2Id.toString(), "stepId", "createUser", "passed", false, "score", 0, "trigger", "PERIODIC")
        );
        assertThat(contentEventHandlerService.handleEvent(failedAgainStep)).isTrue();
        assertThat(learningAttemptRepository.findById(attempt2Id).orElseThrow().getStepsPassed()).isZero();

        // 9. Giảng viên cập nhật và đảo thứ tự lộ trình + thêm Bài 3 (đã có trong published_labs): giữ nguyên tiến độ Bài 1
        UUID lab3Id = UUID.randomUUID();
        publishedLabRepository.save(new dev.crucible.learning.domain.PublishedLabEntity(
                UUID.randomUUID(), lab3Id, 1, "lab-3", "Bài 3: Systemd", BigDecimal.valueOf(100), 3, "ubuntu-nginx:1.1.0", "small", java.time.Instant.now()
        ));
        String updatePathBody = String.format("""
                {
                  "title": "Lộ trình Linux (Cập nhật)",
                  "items": [
                    { "labId": "%s", "minScore": 80 },
                    { "labId": "%s", "minScore": 70 },
                    { "labId": "%s", "minScore": 60 }
                  ]
                }
                """, lab2Id, lab1Id, lab3Id);
        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePathBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].id").value(item2Id.toString()))
                .andExpect(jsonPath("$.items[1].id").value(item1Id.toString()))
                .andExpect(jsonPath("$.items[1].completedStudentCount").value(1));
    }

    @Test
    @DisplayName("Phân quyền CR-DOC-03 mục 3.2 & BR_M3_01: người ngoài lớp nhận 404 cùng thông điệp; TA/SV sửa lộ trình và GV/TA bắt đầu bài nhận 403")
    void authorization_outsider404AndRole403_andM2ErrorHandling() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID taId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        UUID classId = createClassWithStudentAndTa(instructorId, studentId, taId, "IT3070-LP2");

        UUID lab1Id = UUID.randomUUID();
        publishedLabRepository.save(new dev.crucible.learning.domain.PublishedLabEntity(
                UUID.randomUUID(), lab1Id, 1, "auth-lab-1", "Bài kiểm thử phân quyền",
                BigDecimal.valueOf(100), 3, "ubuntu-nginx:1.1.0", "small", java.time.Instant.now()
        ));

        // Từ chối 422 khi labId không tồn tại trên M2 (404) (#3)
        UUID missingLabId = UUID.randomUUID();
        when(labsApi.getLabSummary(missingLabId)).thenThrow(new RestClientResponseException(
                "Not Found", 404, "Not Found", HttpHeaders.EMPTY,
                "{\"code\":\"NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8
        ));
        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "title": "Lộ trình sai lab",
                                  "items": [ { "labId": "%s", "minScore": 50 } ]
                                }
                                """, missingLabId)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // Từ chối 422 khi minScore > maxScore của bài lab (#8)
        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "title": "Lộ trình vượt điểm",
                                  "items": [ { "labId": "%s", "minScore": 150 } ]
                                }
                                """, lab1Id)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        MvcResult saveRes = mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "title": "Lộ trình phân quyền",
                                  "items": [ { "labId": "%s", "minScore": 50 } ]
                                }
                                """, lab1Id)))
                .andExpect(status().isOk())
                .andReturn();
        UUID item1Id = UUID.fromString(
                jsonMapper.readTree(saveRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("items").get(0).get("id").asString()
        );

        // Người ngoài lớp nhận 404 NOT_FOUND giống hệt đối tượng không tồn tại
        MvcResult missingClassRes = mockMvc.perform(get("/v1/classes/{classId}/learning-paths", UUID.randomUUID())
                        .with(tokenOf(outsiderId, "other@sis.hust.edu.vn", "Người Ngoài", "vi", "STUDENT")))
                .andExpect(status().isNotFound())
                .andReturn();
        String missingClassDetail = jsonMapper.readTree(missingClassRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get("detail").asString();

        mockMvc.perform(get("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(outsiderId, "other@sis.hust.edu.vn", "Người Ngoài", "vi", "STUDENT")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value(missingClassDetail));

        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(outsiderId, "other@sis.hust.edu.vn", "Người Ngoài", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "title": "Hack", "items": [] }
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value(missingClassDetail));

        MvcResult missingItemRes = mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", UUID.randomUUID())
                        .with(tokenOf(outsiderId, "other@sis.hust.edu.vn", "Người Ngoài", "vi", "STUDENT")))
                .andExpect(status().isNotFound())
                .andReturn();
        String missingItemDetail = jsonMapper.readTree(missingItemRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get("detail").asString();

        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(outsiderId, "other@sis.hust.edu.vn", "Người Ngoài", "vi", "STUDENT")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value(missingItemDetail));

        // Trợ giảng và sinh viên không sửa được lộ trình -> 403 FORBIDDEN
        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(taId, "ta@sis.hust.edu.vn", "Trợ Giảng", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "title": "TA sửa", "items": [] }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "title": "SV sửa", "items": [] }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Giảng viên, trợ giảng và quản trị viên không tạo lượt luyện tập của lớp -> 403 FORBIDDEN (#2)
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(taId, "ta@sis.hust.edu.vn", "Trợ Giảng", "vi", "INSTRUCTOR")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(UUID.randomUUID(), "admin@sis.hust.edu.vn", "Quản Trị", "vi", "ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Lỗi đầu vào sai định dạng UUID hoặc JSON hỏng -> 400 VALIDATION_FAILED
        mockMvc.perform(get("/v1/classes/{classId}/learning-paths", "not-a-uuid")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        mockMvc.perform(put("/v1/classes/{classId}/learning-paths", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());

        // M2 trả 402 QUOTA_EXHAUSTED -> chuyển tiếp nguyên mã
        when(attemptsApi.createAttempt(any(), any())).thenThrow(new RestClientResponseException(
                "Payment Required", 402, "Payment Required", HttpHeaders.EMPTY,
                "{\"code\":\"QUOTA_EXHAUSTED\",\"detail\":\"Hết hạn mức\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8
        ));
        mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("QUOTA_EXHAUSTED"));

        // M2 không kết nối được -> 500 INTERNAL, không lộ địa chỉ nội bộ, không lưu bản ghi learning_attempts rác
        reset(attemptsApi);
        when(attemptsApi.createAttempt(any(), any()))
                .thenThrow(new ResourceAccessException("I/O error on POST request for \"http://content-service.internal:8082/v1/attempts\""));
        MvcResult connErr = mockMvc.perform(post("/v1/learning-path-items/{itemId}/attempts", item1Id)
                        .with(tokenOf(studentId, "sv1@sis.hust.edu.vn", "Sinh Viên Một", "vi", "STUDENT")))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL"))
                .andReturn();
        assertThat(connErr.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .doesNotContain("content-service.internal");
        assertThat(learningAttemptRepository.findAll()).isEmpty();
    }
}
