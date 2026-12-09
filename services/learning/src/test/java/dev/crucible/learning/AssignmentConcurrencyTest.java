package dev.crucible.learning;

import dev.crucible.learning.domain.AssignmentEntity;
import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LatePolicy;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp đồng thời trên PostgreSQL 18.6: 10 luồng đồng thời của cùng sinh viên
 * gọi tạo lượt bài tập khi max_attempts = 2 -> đúng 2 lượt tạo thành công (201) và 8 luồng nhận 409 ATTEMPT_LIMIT
 * (AC-L1.3, BR-M3.03).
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
class AssignmentConcurrencyTest {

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

    @Test
    @DisplayName("AC_L1_3 BR_M3_03: 10 luồng đồng thời cùng sinh viên khi max_attempts = 2 chỉ tạo đúng 2 lượt và 8 luồng nhận 409 ATTEMPT_LIMIT")
    void tenConcurrentRequests_maxAttemptsTwo_createsExactlyTwoAndRejectsEight_AC_L1_3() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();

        MvcResult createRes = mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code": "IT3070-CONC",
                                  "name": "Lớp Kiểm Thử Đồng Thời",
                                  "semester": "2026.1",
                                  "weeklyMinutes": 1200,
                                  "maxConcurrentSessions": 30
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID classId = UUID.fromString(
                jsonMapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("id").asString()
        );

        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(new MockMultipartFile("file", "s.csv", "text/csv",
                                "student_id,full_name,email\n20229999,SV Đồng Thời,conc@sis.hust.edu.vn\n".getBytes(StandardCharsets.UTF_8)))
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR")))
                .andExpect(status().isOk());

        // Tự gắn user_id cho sinh viên trước khi bắn 10 luồng đồng thời
        mockMvc.perform(get("/v1/classes/{classId}", classId)
                        .with(tokenOf(studentId, "conc@sis.hust.edu.vn", "SV Đồng Thời", "STUDENT")))
                .andExpect(status().isOk());

        UUID labId = UUID.randomUUID();
        AssignmentEntity assignment = assignmentRepository.saveAndFlush(new AssignmentEntity(
                classId, labId, null, "Bài tập giới hạn 2 lượt", null,
                Instant.now().plus(3, ChronoUnit.DAYS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));

        when(attemptsApi.createAttempt(any(), any())).thenAnswer(inv -> {
            Thread.sleep(20); // tăng độ chồng lấn giữa các luồng đồng thời
            return ResponseEntity.status(201).body(
                    new Attempt(UUID.randomUUID(), labId, UUID.randomUUID(), studentId,
                            new AttemptContext(AttemptContext.TypeEnum.ASSIGNMENT, "assignment:" + assignment.getId()),
                            Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                            List.of(), OffsetDateTime.now()).sessionId(UUID.randomUUID())
            );
        });

        int threadCount = 10;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        List<Future<Integer>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                MvcResult res = mockMvc.perform(post("/v1/assignments/{id}/attempts", assignment.getId())
                                .with(tokenOf(studentId, "conc@sis.hust.edu.vn", "SV Đồng Thời", "STUDENT")))
                        .andReturn();
                return res.getResponse().getStatus();
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(15, TimeUnit.SECONDS));
        }
        executor.shutdown();

        long createdCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(createdCount).isEqualTo(2);
        assertThat(conflictCount).isEqualTo(8);
        assertThat(learningAttemptRepository.countByContextTypeAndContextIdAndUserId(
                AttemptContextType.ASSIGNMENT, assignment.getId(), studentId
        )).isEqualTo(2);
    }
}
