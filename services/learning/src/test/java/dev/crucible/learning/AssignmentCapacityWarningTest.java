package dev.crucible.learning;

import dev.crucible.learning.domain.PublishedLabEntity;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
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
import org.springframework.web.client.RestClientResponseException;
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
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp cảnh báo tải cao điểm 3 giờ trước hạn nộp khi giao và đổi hạn bài tập
 * (AC-L1.6, BR-M3.06, UC13).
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
class AssignmentCapacityWarningTest {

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

    private UUID createClassWithStudents(UUID instructorId, String code, int studentCount, int maxConcurrent) throws Exception {
        MvcResult createRes = mockMvc.perform(post("/v1/classes")
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "code": "%s",
                                  "name": "Lớp %s",
                                  "semester": "2026.1",
                                  "weeklyMinutes": 1200,
                                  "maxConcurrentSessions": %d
                                }
                                """, code, code, maxConcurrent)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID classId = UUID.fromString(
                jsonMapper.readTree(createRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("id").asString()
        );

        StringBuilder csv = new StringBuilder("student_id,full_name,email\n");
        for (int i = 1; i <= studentCount; i++) {
            csv.append(code).append("-").append(i)
                    .append(",Sinh Viên ").append(i)
                    .append(",sv").append(i).append(".").append(code.toLowerCase()).append("@sis.hust.edu.vn\n");
        }
        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", classId)
                        .file(new MockMultipartFile("file", "students.csv", "text/csv", csv.toString().getBytes(StandardCharsets.UTF_8)))
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR")))
                .andExpect(status().isOk());

        return classId;
    }

    @Test
    @DisplayName("AC_L1_6 BR_M3_06: Giao bài tập vượt sức chứa hoặc trùng khung bài tập khác trả 202 kèm số liệu, xác nhận thì lưu 201 và PATCH đổi hạn kiểm tra lại")
    void capacityWarning_overlappingAndConfirmAndReschedule_AC_L1_6() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID classA = createClassWithStudents(instructorId, "CAP-A", 20, 30); // estimated = ceil(0.5 * 20) = 10
        UUID classB = createClassWithStudents(instructorId, "CAP-B", 20, 30); // estimated = ceil(0.5 * 20) = 10

        UUID labId = UUID.randomUUID();
        publishedLabRepository.save(new PublishedLabEntity(
                UUID.randomUUID(), labId, 1, "lab-cap", "Lab Tải", BigDecimal.valueOf(100), 4, "img", "small", Instant.now()
        ));

        Instant dueA = Instant.now().plus(4, ChronoUnit.DAYS);
        // M1 còn 15 chỗ -> bài tập lớp A (10 phiên <= 15) lưu ngay 201
        when(capacityApi.getCapacity(any(), any(), any())).thenReturn(ResponseEntity.ok(
                new GetCapacity200Response(Profile.SMALL, 30, 15, 15)
        ));

        mockMvc.perform(post("/v1/classes/{classId}/assignments", classA)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "labId": "%s",
                                  "title": "BT Lớp A",
                                  "dueAt": "%s",
                                  "maxAttempts": 2,
                                  "latePolicy": "REJECT"
                                }
                                """, labId, dueA)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.saved").value(true));

        // Lớp B giao bài có hạn nộp cách Lớp A 1 giờ (trùng khung 3 giờ cao điểm):
        // availableSlots = 15, overlapping = 10 -> effectiveAvailable = 5 < estimated(10) -> trả 202, CHƯA lưu
        Instant dueB = dueA.plus(1, ChronoUnit.HOURS);
        mockMvc.perform(post("/v1/classes/{classId}/assignments", classB)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "labId": "%s",
                                  "title": "BT Lớp B Trùng Khung",
                                  "dueAt": "%s",
                                  "maxAttempts": 2,
                                  "latePolicy": "REJECT"
                                }
                                """, labId, dueB)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.saved").value(false))
                .andExpect(jsonPath("$.capacityWarning.estimatedSessions").value(10))
                .andExpect(jsonPath("$.capacityWarning.availableSlots").value(15))
                .andExpect(jsonPath("$.capacityWarning.overlappingAssignmentSessions").value(10))
                .andExpect(jsonPath("$.capacityWarning.effectiveAvailableSlots").value(5))
                .andExpect(jsonPath("$.capacityWarning.exceedsClusterCapacity").value(true));

        assertThat(assignmentRepository.findByClassIdOrderByDueAtAscCreatedAtAsc(classB)).isEmpty();

        // Gửi lại với confirmCapacityWarning = true -> lưu thành công 201
        MvcResult createdB = mockMvc.perform(post("/v1/classes/{classId}/assignments", classB)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "labId": "%s",
                                  "title": "BT Lớp B Trùng Khung",
                                  "dueAt": "%s",
                                  "maxAttempts": 2,
                                  "latePolicy": "REJECT",
                                  "confirmCapacityWarning": true
                                }
                                """, labId, dueB)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.saved").value(true))
                .andReturn();
        UUID assignmentBId = UUID.fromString(
                jsonMapper.readTree(createdB.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("assignment").get("id").asString()
        );

        // Đổi hạn nộp bài tập B sang khung vẫn trùng và chưa xác nhận -> 202 Accepted
        mockMvc.perform(patch("/v1/assignments/{id}", assignmentBId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "dueAt": "%s"
                                }
                                """, dueA.plus(30, ChronoUnit.MINUTES))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.saved").value(false))
                .andExpect(jsonPath("$.capacityWarning.exceedsClusterCapacity").value(true));
    }

    @Test
    @DisplayName("AC_L1_6 BR_M3_06: Khi M1 trả 501 NOT_IMPLEMENTED vẫn kiểm tra trần phiên đồng thời của lớp (max_concurrent_sessions)")
    void capacityWarning_whenM1Returns501_stillChecksClassConcurrentLimit_AC_L1_6() throws Exception {
        UUID instructorId = UUID.randomUUID();
        // 20 SV -> estimated = 10 > classMaxConcurrentSessions = 6
        UUID classSmallLimit = createClassWithStudents(instructorId, "CAP-LIM", 20, 6);
        UUID labId = UUID.randomUUID();
        publishedLabRepository.save(new PublishedLabEntity(
                UUID.randomUUID(), labId, 1, "lab-lim", "Lab Giới Hạn", BigDecimal.valueOf(100), 2, "img", "small", Instant.now()
        ));

        when(capacityApi.getCapacity(any(), any(), any())).thenThrow(new RestClientResponseException(
                "Not Implemented", 501, "Not Implemented", HttpHeaders.EMPTY,
                "{\"code\":\"NOT_IMPLEMENTED\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8
        ));

        Instant dueAt = Instant.now().plus(5, ChronoUnit.DAYS);
        mockMvc.perform(post("/v1/classes/{classId}/assignments", classSmallLimit)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "labId": "%s",
                                  "title": "BT Vượt Trần Lớp",
                                  "dueAt": "%s",
                                  "maxAttempts": 2,
                                  "latePolicy": "REJECT"
                                }
                                """, labId, dueAt)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.saved").value(false))
                .andExpect(jsonPath("$.capacityWarning.estimatedSessions").value(10))
                .andExpect(jsonPath("$.capacityWarning.classMaxConcurrentSessions").value(6))
                .andExpect(jsonPath("$.capacityWarning.exceedsClassLimit").value(true))
                .andExpect(jsonPath("$.capacityWarning.exceedsClusterCapacity").value(false));
    }

    @Test
    @DisplayName("Giao bài tập với labId không tồn tại trên M2 (404) trả 422 VALIDATION_FAILED")
    void createAssignment_missingLabOnM2_returns422() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID classId = createClassWithStudents(instructorId, "CAP-422", 10, 20);
        UUID missingLabId = UUID.randomUUID();

        when(labsApi.getLabSummary(missingLabId)).thenThrow(new RestClientResponseException(
                "Not Found", 404, "Not Found", HttpHeaders.EMPTY,
                "{\"code\":\"NOT_FOUND\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8
        ));

        mockMvc.perform(post("/v1/classes/{classId}/assignments", classId)
                        .with(tokenOf(instructorId, "gv@sis.hust.edu.vn", "Giảng Viên", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "labId": "%s",
                                  "title": "BT sai lab",
                                  "dueAt": "%s",
                                  "maxAttempts": 2,
                                  "latePolicy": "REJECT"
                                }
                                """, missingLabId, Instant.now().plus(3, ChronoUnit.DAYS))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}
