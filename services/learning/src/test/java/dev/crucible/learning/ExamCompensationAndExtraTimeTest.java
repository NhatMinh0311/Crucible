package dev.crucible.learning;

import dev.crucible.learning.application.ContentEventHandlerService;
import dev.crucible.learning.application.RuntimeEventHandlerService;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.platform.events.EventEnvelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp bù giờ tự động (runtime.session.lost + content.attempt.resumed),
 * xử lý dừng bất thường không bù giờ (OUT_OF_MEMORY / ENVIRONMENT_FAILED) và cộng giờ thủ công / đề xuất của trợ giảng
 * trên PostgreSQL 18.6 (AC-L2.4, AC-L2.11, AC-L2.12, BR-M3.10, BR-M3.16, BR-M3.17).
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
class ExamCompensationAndExtraTimeTest {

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
    private NotificationRepository notificationRepository;
    @Autowired
    private RuntimeEventHandlerService runtimeEventHandlerService;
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
    private ReservationsApi reservationsApi;
    @MockitoBean
    private AttemptsApi attemptsApi;
    @MockitoBean
    private LabsApi labsApi;
    @MockitoBean
    private JavaMailSenderImpl mailSender;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(springSecurity())
                .build();
        notificationRepository.deleteAll();
        examTimeAdjustmentRepository.deleteAll();
        learningAttemptRepository.deleteAll();
        examRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
    }

    @Test
    @DisplayName("AC_L2_4 AC_L2_11 BR_M3_10 BR_M3_16: LOST -> resumed bù đúng event.time - lost_at tối đa 15p; OOM/ENVIRONMENT_FAILED không bù giờ")
    void autoCompensationAndAbnormalTermination_AC_L2_4_AC_L2_11() {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID sessionId1 = UUID.randomUUID();
        UUID sessionId2 = UUID.randomUUID();

        ClassEntity clazz = classRepository.save(new ClassEntity("IT4060-COMP", "HĐH", "2026.1", instructorId, 1200, 30));
        Instant endTime = Instant.now().plus(60, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);

        ExamEntity exam = new ExamEntity();
        exam.setId(UUID.randomUUID());
        exam.setClassId(clazz.getId());
        exam.setLabId(labId);
        exam.setVersionId(UUID.randomUUID());
        exam.setTitle("Thi bù giờ");
        exam.setStartTime(Instant.now().minus(10, ChronoUnit.MINUTES));
        exam.setEndTime(endTime);
        exam.setEntryDeadline(Instant.now().plus(20, ChronoUnit.MINUTES));
        exam.setAutoCompensationMaxMinutes(15);
        exam.setExtraTimeMaxMinutes(30);
        exam.setReservationRef("exam:" + exam.getId());
        exam.setStatus(ExamStatus.IN_PROGRESS);
        examRepository.saveAndFlush(exam);

        UUID attemptId = UUID.randomUUID();
        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, sessionId1, studentId, clazz.getId(),
                AttemptContextType.EXAM, exam.getReservationRef(), exam.getId(), labId, exam.getVersionId(), 1
        );
        attempt.setEffectiveDeadline(endTime);
        learningAttemptRepository.saveAndFlush(attempt);

        // 1) Nhận runtime.session.lost rồi content.attempt.resumed sau 20 phút -> bị chặn trần 15 phút (900s)
        Instant lostAt = Instant.now().minus(25, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant resumedEventTime = lostAt.plus(20, ChronoUnit.MINUTES);

        runtimeEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.session.lost",
                lostAt.atOffset(ZoneOffset.UTC), sessionId1.toString(), 1L, null, "application/json",
                Map.of(
                        "sessionId", sessionId1.toString(),
                        "lostAt", lostAt.atOffset(ZoneOffset.UTC).toString(),
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        ));

        LearningAttemptEntity afterLost = learningAttemptRepository.findById(attemptId).orElseThrow();
        assertThat(afterLost.getState()).isEqualTo(LearningAttemptState.LOST);
        assertThat(afterLost.getLostAt()).isEqualTo(lostAt);

        contentEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/content-service", "content.attempt.resumed",
                resumedEventTime.atOffset(ZoneOffset.UTC), attemptId.toString(), 1L, null, "application/json",
                Map.of(
                        "attemptId", attemptId.toString(),
                        "userId", studentId.toString(),
                        "sessionId", sessionId2.toString(),
                        "previousSessionId", sessionId1.toString()
                )
        ));

        LearningAttemptEntity afterResumed = learningAttemptRepository.findById(attemptId).orElseThrow();
        assertThat(afterResumed.getState()).isEqualTo(LearningAttemptState.ACTIVE);
        assertThat(afterResumed.getSessionId()).isEqualTo(sessionId2);
        assertThat(afterResumed.getLostAt()).isNull();
        assertThat(afterResumed.getAutoCompensatedSeconds()).isEqualTo(900);
        assertThat(afterResumed.getEffectiveDeadline()).isEqualTo(endTime.plusSeconds(900));

        List<ExamTimeAdjustmentEntity> adjustments = examTimeAdjustmentRepository.findByExamIdOrderByCreatedAtDesc(exam.getId());
        assertThat(adjustments).hasSize(1);
        assertThat(adjustments.getFirst().getAdjustmentType()).isEqualTo(ExamTimeAdjustmentType.AUTO_COMPENSATION);
        assertThat(adjustments.getFirst().getDurationSeconds()).isEqualTo(900);

        // 2) Nhận runtime.session.terminated (OUT_OF_MEMORY) -> không đặt lost_at, không bù thêm giờ (AC-L2.11)
        runtimeEventHandlerService.handleEvent(new EventEnvelope<>(
                "1.0", UUID.randomUUID(), "/crucible/runtime-api", "runtime.session.terminated",
                OffsetDateTime.now(ZoneOffset.UTC), sessionId2.toString(), 1L, null, "application/json",
                Map.of(
                        "sessionId", sessionId2.toString(),
                        "endReason", "OUT_OF_MEMORY",
                        "endedAt", OffsetDateTime.now(ZoneOffset.UTC).toString(),
                        "usedMinutes", 10,
                        "labels", Map.of("attemptId", attemptId.toString())
                )
        ));

        LearningAttemptEntity afterOom = learningAttemptRepository.findById(attemptId).orElseThrow();
        assertThat(afterOom.getState()).isEqualTo(LearningAttemptState.ACTIVE);
        assertThat(afterOom.getLostAt()).isNull();
        assertThat(afterOom.getAutoCompensatedSeconds()).isEqualTo(900);
    }

    @Test
    @DisplayName("AC_L2_12 BR_M3_17: Trợ giảng đề xuất cộng giờ -> GV duyệt tăng effective_deadline và gửi thông báo; vượt 30p trả 409 EXTRA_TIME_LIMIT")
    void extraTimeProposalApprovalAndLimit_AC_L2_12_BR_M3_17() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID taId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();

        ClassEntity clazz = classRepository.save(new ClassEntity("IT4060-EXTRA", "HĐH", "2026.1", instructorId, 1200, 30));
        classMemberRepository.save(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, taId, ClassRole.TEACHING_ASSISTANT, null, "TA", "ta@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@sis.hust.edu.vn"));

        Instant endTime = Instant.now().plus(50, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        ExamEntity exam = new ExamEntity();
        exam.setId(UUID.randomUUID());
        exam.setClassId(clazz.getId());
        exam.setLabId(UUID.randomUUID());
        exam.setVersionId(UUID.randomUUID());
        exam.setTitle("Thi cộng giờ");
        exam.setStartTime(Instant.now().minus(10, ChronoUnit.MINUTES));
        exam.setEndTime(endTime);
        exam.setEntryDeadline(Instant.now().plus(20, ChronoUnit.MINUTES));
        exam.setExtraTimeMaxMinutes(30);
        exam.setReservationRef("exam:" + exam.getId());
        exam.setStatus(ExamStatus.IN_PROGRESS);
        examRepository.saveAndFlush(exam);

        UUID attemptId = UUID.randomUUID();
        LearningAttemptEntity attempt = new LearningAttemptEntity(
                attemptId, UUID.randomUUID(), studentId, clazz.getId(),
                AttemptContextType.EXAM, exam.getReservationRef(), exam.getId(), exam.getLabId(), exam.getVersionId(), 1
        );
        attempt.setEffectiveDeadline(endTime);
        learningAttemptRepository.saveAndFlush(attempt);

        // Trợ giảng đề xuất cộng 20 phút -> PENDING + gửi thông báo EXTRA_TIME_PROPOSED cho GV
        String proposeBody = String.format("""
                {
                  "userId": "%s",
                  "minutes": 20,
                  "reason": "Máy tính phòng thi bị treo trình duyệt"
                }
                """, studentId);
        MvcResult proposeRes = mockMvc.perform(post("/v1/exams/{examId}/time-adjustments", exam.getId())
                        .with(userJwt(taId, "ta@hust.edu.vn", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(proposeBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        UUID adjustmentId = UUID.fromString(jsonMapper.readTree(proposeRes.getResponse().getContentAsString()).get("id").asString());
        assertThat(notificationRepository.findAll())
                .anyMatch(n -> n.getUserId().equals(instructorId) && n.getType() == NotificationType.EXTRA_TIME_PROPOSED);

        // Giảng viên duyệt -> APPROVED, effective_deadline tăng 20 phút, gửi EXAM_EXTRA_TIME_GRANTED cho SV
        mockMvc.perform(patch("/v1/exam-time-adjustments/{id}", adjustmentId)
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approve\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        LearningAttemptEntity updatedAttempt = learningAttemptRepository.findById(attemptId).orElseThrow();
        assertThat(updatedAttempt.getExtraTimeMinutes()).isEqualTo(20);
        assertThat(updatedAttempt.getEffectiveDeadline()).isEqualTo(endTime.plus(20, ChronoUnit.MINUTES));
        assertThat(notificationRepository.findAll())
                .anyMatch(n -> n.getUserId().equals(studentId) && n.getType() == NotificationType.EXAM_EXTRA_TIME_GRANTED);

        // Giảng viên cộng thêm 15 phút nữa (20 + 15 = 35 > 30) -> 409 EXTRA_TIME_LIMIT
        String overLimitBody = String.format("""
                {
                  "userId": "%s",
                  "minutes": 15,
                  "reason": "Cộng thêm lần 2 vượt trần"
                }
                """, studentId);
        mockMvc.perform(post("/v1/exams/{examId}/time-adjustments", exam.getId())
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overLimitBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXTRA_TIME_LIMIT"));
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor userJwt(
            UUID userId, String email, String... roles) {
        List<GrantedAuthority> authorities = java.util.Arrays.stream(roles)
                .map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        return jwt()
                .jwt(builder -> builder.subject(userId.toString()).claim("email", email).claim("name", email))
                .authorities(authorities);
    }
}
