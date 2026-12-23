package dev.crucible.learning;

import dev.crucible.learning.application.AutoSubmitExamsTask;
import dev.crucible.learning.application.ExamLifecycleTask;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.Attempt;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptContext;
import dev.crucible.learning.infrastructure.content.generated.model.AttemptCreate;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp phòng chờ thi, vào thi đồng loạt (sessionUntil, reservationRef),
 * chặn vào sau hạn chót, nộp bài sớm và AutoSubmitExamsTask phát sự kiện learning.exam.closed
 * (AC-L2.2, AC-L2.3, AC-L2.7, AC-L2.8, BR-M3.08, BR-M3.09, BR-M3.12, BR-M3.13, BR-M3.25).
 */
@SpringBootTest(properties = {
        "crucible.events.relay-interval=1h",
        "crucible.assignments.auto-submit-interval=1h",
        "crucible.notifications.email-send-interval=1h",
        "crucible.notifications.deadline-reminder-interval=1h",
        "crucible.exams.lifecycle-interval=1h",
        "crucible.exams.auto-submit-interval=1h",
        "crucible.exams.waiting-room-check-lab-id=11111111-1111-1111-1111-111111111111"
})
@Import(TestcontainersConfiguration.class)
class ExamLifecycleAndSubmissionTest {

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
    private ExamLifecycleTask examLifecycleTask;
    @Autowired
    private AutoSubmitExamsTask autoSubmitExamsTask;
    @Autowired
    private JdbcTemplate jdbcTemplate;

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
        examTimeAdjustmentRepository.deleteAll();
        learningAttemptRepository.deleteAll();
        examRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM crucible_outbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, capacityApi, reservationsApi, attemptsApi, labsApi, mailSender);
    }

    @Test
    @DisplayName("BR_M3_25: Phòng chờ thi mở đúng lúc và connection-check tạo lượt PRACTICE với context.ref = lobby:<examId>")
    void waitingRoomConnectionCheck_createsLobbyPracticeAttempt_BR_M3_25() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        ClassEntity clazz = classRepository.save(new ClassEntity("IT4060-LOBBY", "HĐH", "2026.1", instructorId, 1200, 30));
        classMemberRepository.save(new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220001", "SV", "sv@sis.hust.edu.vn"));

        ExamEntity exam = new ExamEntity();
        exam.setId(UUID.randomUUID());
        exam.setClassId(clazz.getId());
        exam.setLabId(UUID.randomUUID());
        exam.setVersionId(UUID.randomUUID());
        exam.setTitle("Thi phòng chờ");
        exam.setStartTime(Instant.now().plus(10, ChronoUnit.MINUTES));
        exam.setEndTime(Instant.now().plus(100, ChronoUnit.MINUTES));
        exam.setEntryDeadline(Instant.now().plus(40, ChronoUnit.MINUTES));
        exam.setWaitingRoomMinutes(15);
        exam.setReservationRef("exam:" + exam.getId());
        exam.setStatus(ExamStatus.SCHEDULED);
        examRepository.saveAndFlush(exam);

        // Chạy lifecycle task -> chuyển SCHEDULED -> WAITING_ROOM vì còn 10p <= 15p
        assertThat(examLifecycleTask.advanceExamStates()).isEqualTo(1);
        assertThat(examRepository.findById(exam.getId()).orElseThrow().getStatus()).isEqualTo(ExamStatus.WAITING_ROOM);

        UUID checkAttemptId = UUID.randomUUID();
        when(attemptsApi.createAttempt(any(), any())).thenReturn(ResponseEntity.status(201).body(
                new Attempt(
                        checkAttemptId, UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        UUID.randomUUID(), studentId,
                        new AttemptContext(AttemptContext.TypeEnum.PRACTICE, "lobby:" + exam.getId()),
                        Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.TEN, List.of(), OffsetDateTime.now(ZoneOffset.UTC)
                )
        ));

        mockMvc.perform(post("/v1/exams/{examId}/connection-check", exam.getId())
                        .with(userJwt(studentId, "sv@sis.hust.edu.vn", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(checkAttemptId.toString()));

        ArgumentCaptor<AttemptCreate> captor = ArgumentCaptor.forClass(AttemptCreate.class);
        verify(attemptsApi).createAttempt(any(), captor.capture());
        assertThat(captor.getValue().getContext().getType()).isEqualTo(AttemptContext.TypeEnum.PRACTICE);
        assertThat(captor.getValue().getContext().getRef()).isEqualTo("lobby:" + exam.getId());
    }

    @Test
    @DisplayName("AC_L2_2 AC_L2_3 AC_L2_7 AC_L2_8: Bắt đầu thi truyền sessionUntil & reservationRef; nộp sớm hết hiệu lực đề xuất; AutoSubmit đóng kỳ thi và phát learning.exam.closed")
    void startEarlySubmitAndAutoSubmitExam_AC_L2_2_AC_L2_3_AC_L2_8() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID svEarlyId = UUID.randomUUID();
        UUID svAutoId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        ClassEntity clazz = classRepository.save(new ClassEntity("IT4060-EXAM", "HĐH", "2026.1", instructorId, 1200, 30));
        classMemberRepository.save(new ClassMemberEntity(clazz, svEarlyId, ClassRole.STUDENT, "20220001", "SV Nộp Sớm", "s1@sis.hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, svAutoId, ClassRole.STUDENT, "20220002", "SV Hết Giờ", "s2@sis.hust.edu.vn"));

        Instant start = Instant.now().minus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant end = Instant.now().plus(60, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant entry = Instant.now().plus(20, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);

        ExamEntity exam = new ExamEntity();
        exam.setId(UUID.randomUUID());
        exam.setClassId(clazz.getId());
        exam.setLabId(labId);
        exam.setVersionId(versionId);
        exam.setTitle("Thi chính thức");
        exam.setStartTime(start);
        exam.setEndTime(end);
        exam.setEntryDeadline(entry);
        exam.setFeedbackMode(ExamFeedbackMode.DISABLED);
        exam.setHintsEnabled(false);
        exam.setAutoCompensationMaxMinutes(15);
        exam.setExtraTimeMaxMinutes(30);
        exam.setReservationRef("exam:" + exam.getId());
        exam.setStatus(ExamStatus.IN_PROGRESS);
        examRepository.saveAndFlush(exam);

        UUID attempt1Id = UUID.randomUUID();
        UUID attempt2Id = UUID.randomUUID();
        when(attemptsApi.createAttempt(any(), any())).thenAnswer(inv -> {
            AttemptCreate req = inv.getArgument(1);
            UUID aid = req.getUserId().equals(svEarlyId) ? attempt1Id : attempt2Id;
            return ResponseEntity.status(201).body(
                    new Attempt(
                            aid, labId, versionId, req.getUserId(), req.getContext(),
                            Attempt.StateEnum.IN_PROGRESS, BigDecimal.ZERO, BigDecimal.valueOf(100),
                            List.of(), OffsetDateTime.now(ZoneOffset.UTC)
                    ).sessionId(UUID.randomUUID()).variant(Map.of("PORT", "8085"))
            );
        });

        // 2 sinh viên bắt đầu thi
        mockMvc.perform(post("/v1/exams/{examId}/attempts", exam.getId())
                        .with(userJwt(svEarlyId, "s1@sis.hust.edu.vn", "STUDENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.attemptId").value(attempt1Id.toString()));

        ArgumentCaptor<AttemptCreate> createCaptor = ArgumentCaptor.forClass(AttemptCreate.class);
        verify(attemptsApi).createAttempt(any(), createCaptor.capture());
        assertThat(createCaptor.getValue().getReservationRef()).isEqualTo("exam:" + exam.getId());
        assertThat(createCaptor.getValue().getSessionUntil())
                .isEqualTo(end.plus(45, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC));
        assertThat(createCaptor.getValue().getCheckFeedback()).isEqualTo(AttemptCreate.CheckFeedbackEnum.DISABLED);
        assertThat(learningAttemptRepository.findById(attempt1Id).orElseThrow().getVariantValues())
                .containsEntry("PORT", "8085");

        mockMvc.perform(post("/v1/exams/{examId}/attempts", exam.getId())
                        .with(userJwt(svAutoId, "s2@sis.hust.edu.vn", "STUDENT")))
                .andExpect(status().isCreated());

        // Tạo 1 đề xuất cộng giờ PENDING cho svEarly -> khi svEarly nộp sớm phải chuyển sang EXPIRED (BR-M3.13)
        ExamTimeAdjustmentEntity pendingAdj = new ExamTimeAdjustmentEntity();
        pendingAdj.setExamId(exam.getId());
        pendingAdj.setUserId(svEarlyId);
        pendingAdj.setAdjustmentType(ExamTimeAdjustmentType.INSTRUCTOR_EXTRA);
        pendingAdj.setStatus(ExamTimeAdjustmentStatus.PENDING);
        pendingAdj.setMinutes(10);
        pendingAdj.setDurationSeconds(600);
        pendingAdj.setReason("Mạng chập chờn");
        pendingAdj = examTimeAdjustmentRepository.saveAndFlush(pendingAdj);

        mockMvc.perform(post("/v1/exams/{examId}/submit", exam.getId())
                        .with(userJwt(svEarlyId, "s1@sis.hust.edu.vn", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUBMITTED"));

        verify(attemptsApi).submitAttempt(attempt1Id);
        assertThat(examTimeAdjustmentRepository.findById(pendingAdj.getId()).orElseThrow().getStatus())
                .isEqualTo(ExamTimeAdjustmentStatus.EXPIRED);

        // Nộp rồi không thể vào lại (409 EXAM_ALREADY_SUBMITTED)
        mockMvc.perform(post("/v1/exams/{examId}/attempts", exam.getId())
                        .with(userJwt(svEarlyId, "s1@sis.hust.edu.vn", "STUDENT")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXAM_ALREADY_SUBMITTED"));

        // Đưa end_time và effective_deadline của svAuto về quá khứ -> chạy AutoSubmitExamsTask
        Instant past = Instant.now().minus(1, ChronoUnit.MINUTES);
        ExamEntity toEnd = examRepository.findById(exam.getId()).orElseThrow();
        toEnd.setEndTime(past);
        examRepository.saveAndFlush(toEnd);
        LearningAttemptEntity a2 = learningAttemptRepository.findById(attempt2Id).orElseThrow();
        a2.setEffectiveDeadline(past);
        learningAttemptRepository.saveAndFlush(a2);

        int submitted = autoSubmitExamsTask.processOverdueExamAttemptsAndCloseExams();
        assertThat(submitted).isEqualTo(1);
        verify(attemptsApi).submitAttempt(attempt2Id);
        assertThat(examRepository.findById(exam.getId()).orElseThrow().getStatus()).isEqualTo(ExamStatus.ENDED);

        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM crucible_outbox WHERE type = 'learning.exam.closed' AND subject = ?",
                Integer.class, exam.getId().toString()
        );
        assertThat(outboxCount).isEqualTo(1);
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
