package dev.crucible.learning;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.LabSummary;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
 * Kiểm thử tích hợp lên lịch kỳ thi, đặt trước tài nguyên (warmImages, warmCapabilities),
 * đổi giờ, hủy kỳ thi và đồng bộ sĩ số lớp trên PostgreSQL 18.6
 * (AC-L2.1, AC-L2.13, AC-R2.7, BR-M3.07, BR-M3.18).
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
class ExamSchedulingTest {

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
    private PublishedLabRepository publishedLabRepository;
    @Autowired
    private NotificationRepository notificationRepository;
    @Autowired
    private EmailOutboxRepository emailOutboxRepository;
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
        emailOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        examTimeAdjustmentRepository.deleteAll();
        learningAttemptRepository.deleteAll();
        examRepository.deleteAll();
        publishedLabRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM crucible_outbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, capacityApi, reservationsApi, attemptsApi, labsApi, mailSender);

        when(quotaApi.getQuotaAccount(any())).thenReturn(ResponseEntity.ok(
                new QuotaAccount("instructor:default", 6000, 100, 120, 2, OffsetDateTime.now())
                        .allocatedWeeklyMinutes(1200)
        ));
    }

    @Test
    @DisplayName("AC_L2_1 AC_R2_7 BR_M3_07: Lên lịch truyền warmImages + warmCapabilities, đổi giờ qua resizeReservation, hủy qua cancelReservation")
    void scheduleRescheduleAndCancelExam_AC_L2_1_AC_R2_7() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();

        ClassEntity clazz = classRepository.save(new ClassEntity(
                "IT4060-EXAM1", "Hệ điều hành", "2026.1", instructorId, 1200, 30
        ));
        classMemberRepository.save(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "20220001", "SV 1", "sv1@sis.hust.edu.vn"));

        LabSummary summary = new LabSummary(
                labId, versionId, 3, "net-routing", "Bài thi định tuyến",
                LabSummary.DifficultyEnum.ADVANCED, 90, BigDecimal.valueOf(100), 4,
                List.of("network"), "crucible/ubuntu-net:2.0", LabSummary.ProfileEnum.MEDIUM
        ).capabilities(List.of(LabSummary.CapabilitiesEnum.NET_ADMIN));
        when(labsApi.getLabSummary(labId)).thenReturn(ResponseEntity.ok(summary));

        Instant start = Instant.now().plus(24, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant end = start.plus(90, ChronoUnit.MINUTES);
        Instant entry = start.plus(30, ChronoUnit.MINUTES);

        when(reservationsApi.createReservation(any(), any())).thenAnswer(inv -> {
            ReservationCreate req = inv.getArgument(1);
            return ResponseEntity.status(HttpStatus.CREATED).body(new Reservation(
                    reservationId, req.getReservationRef(), req.getQuotaAccountRef(), BigDecimal.valueOf(1.5),
                    req.getProfile(), req.getSlots(), 0, req.getStartsAt(), req.getEndsAt()
            ));
        });

        String createBody = String.format("""
                {
                  "labId": "%s",
                  "title": "Thi giữa kỳ mạng",
                  "startTime": "%s",
                  "endTime": "%s",
                  "entryDeadline": "%s",
                  "feedbackMode": "RECORDED_ONLY",
                  "hintsEnabled": false
                }
                """, labId, start, end, entry);

        MvcResult createdResult = mockMvc.perform(post("/v1/classes/{classId}/exams", clazz.getId())
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versionId").value(versionId.toString()))
                .andExpect(jsonPath("$.reservedSlots").value(1))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andReturn();

        ArgumentCaptor<ReservationCreate> resCaptor = ArgumentCaptor.forClass(ReservationCreate.class);
        verify(reservationsApi).createReservation(any(), resCaptor.capture());
        assertThat(resCaptor.getValue().getWarmImages()).containsExactly("crucible/ubuntu-net:2.0");
        assertThat(resCaptor.getValue().getWarmCapabilities())
                .containsExactly(ReservationCreate.WarmCapabilitiesEnum.NET_ADMIN);
        assertThat(resCaptor.getValue().getProfile()).isEqualTo(Profile.MEDIUM);

        UUID examId = UUID.fromString(jsonMapper.readTree(createdResult.getResponse().getContentAsString()).get("id").asString());

        // Đổi giờ thi gặp 409 RESERVATION_STARTED -> giữ nguyên giờ cũ và chuyển tiếp mã lỗi
        when(reservationsApi.resizeReservation(eq(reservationId), any())).thenThrow(
                HttpClientErrorException.create(
                        HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY,
                        "{\"code\":\"RESERVATION_STARTED\",\"detail\":\"Đã bắt đầu giữ chỗ\"}".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8
                )
        );
        String rescheduleBody = String.format("""
                {
                  "startTime": "%s",
                  "endTime": "%s",
                  "entryDeadline": "%s"
                }
                """, start.plus(2, ChronoUnit.HOURS), end.plus(2, ChronoUnit.HOURS), entry.plus(2, ChronoUnit.HOURS));

        mockMvc.perform(patch("/v1/exams/{examId}", examId)
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_STARTED"));
        assertThat(examRepository.findById(examId).orElseThrow().getStartTime()).isEqualTo(start);

        // Hủy kỳ thi trước giờ bắt đầu -> gọi cancelReservation (AC-R2.7)
        mockMvc.perform(delete("/v1/exams/{examId}", examId)
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR")))
                .andExpect(status().isNoContent());

        verify(reservationsApi).cancelReservation(reservationId);
        assertThat(examRepository.findById(examId).orElseThrow().getStatus()).isEqualTo(ExamStatus.CANCELLED);
    }

    @Test
    @DisplayName("AC_L2_13 BR_M3_18: Tăng sĩ số qua CSV gặp thiếu chỗ ghi shortfall + thông báo GV + thử lại thành công; giảm sĩ số gặp SLOTS_IN_USE không báo lỗi")
    void reservationSync_onCsvImportIncreaseAndMemberRemovalDecrease_AC_L2_13_BR_M3_18() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID student1Id = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();

        ClassEntity clazz = classRepository.save(new ClassEntity(
                "IT4060-SYNC", "Hệ điều hành", "2026.1", instructorId, 1200, 30
        ));
        classMemberRepository.save(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn"));
        ClassMemberEntity sv1 = classMemberRepository.save(new ClassMemberEntity(clazz, student1Id, ClassRole.STUDENT, "20220001", "SV 1", "sv1@sis.hust.edu.vn"));

        ExamEntity exam = new ExamEntity();
        exam.setId(UUID.randomUUID());
        exam.setClassId(clazz.getId());
        exam.setLabId(labId);
        exam.setVersionId(versionId);
        exam.setTitle("Thi giữa kỳ");
        exam.setStartTime(Instant.now().plus(10, ChronoUnit.HOURS));
        exam.setEndTime(Instant.now().plus(12, ChronoUnit.HOURS));
        exam.setEntryDeadline(Instant.now().plus(11, ChronoUnit.HOURS));
        exam.setReservationId(reservationId);
        exam.setReservationRef("exam:" + exam.getId());
        exam.setReservedSlots(1);
        exam.setStatus(ExamStatus.SCHEDULED);
        examRepository.saveAndFlush(exam);

        // Tăng sĩ số lên 3 qua CSV nhưng M1 trả 409 CAPACITY_UNAVAILABLE
        when(reservationsApi.resizeReservation(eq(reservationId), any())).thenThrow(
                HttpClientErrorException.create(
                        HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY,
                        "{\"code\":\"CAPACITY_UNAVAILABLE\"}".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8
                )
        );

        String csv = "student_id,full_name,email\n20220002,SV 2,sv2@sis.hust.edu.vn\n20220003,SV 3,sv3@sis.hust.edu.vn\n";
        MockMultipartFile file = new MockMultipartFile("file", "students.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/v1/classes/{classId}/members/csv-import", clazz.getId())
                        .file(file)
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCount").value(2));

        ExamEntity afterShortfall = examRepository.findById(exam.getId()).orElseThrow();
        assertThat(afterShortfall.getReservedSlots()).isEqualTo(1);
        assertThat(afterShortfall.getShortfallSlots()).isEqualTo(2);
        assertThat(afterShortfall.getShortfallReason()).isEqualTo("CAPACITY_UNAVAILABLE");
        assertThat(notificationRepository.findAll())
                .anyMatch(n -> n.getUserId().equals(instructorId) && n.getType() == NotificationType.EXAM_RESERVATION_SHORTFALL);

        // Giảng viên bấm nút "Thử lại đặt trước" -> thành công nâng lên 3 chỗ
        reset(reservationsApi);
        when(reservationsApi.resizeReservation(eq(reservationId), any())).thenReturn(ResponseEntity.ok(new Reservation(
                reservationId, exam.getReservationRef(), clazz.getQuotaAccountRef(), BigDecimal.valueOf(6),
                Profile.SMALL, 3, 0, exam.getStartTime().atOffset(ZoneOffset.UTC), exam.getEndTime().atOffset(ZoneOffset.UTC)
        )));

        mockMvc.perform(post("/v1/exams/{examId}/reservation-sync", exam.getId())
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservedSlots").value(3))
                .andExpect(jsonPath("$.shortfallSlots").value(0));

        // Giảm sĩ số xuống 2 khi M1 trả 409 RESERVATION_SLOTS_IN_USE -> xóa SV vẫn thành công, giữ nguyên 3 chỗ, không cảnh báo mới
        long notifCountBefore = notificationRepository.count();
        reset(reservationsApi);
        when(reservationsApi.resizeReservation(eq(reservationId), any())).thenThrow(
                HttpClientErrorException.create(
                        HttpStatus.CONFLICT, "Conflict", HttpHeaders.EMPTY,
                        "{\"code\":\"RESERVATION_SLOTS_IN_USE\"}".getBytes(StandardCharsets.UTF_8),
                        StandardCharsets.UTF_8
                )
        );

        mockMvc.perform(delete("/v1/classes/{classId}/members/{memberId}", clazz.getId(), sv1.getId())
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "INSTRUCTOR")))
                .andExpect(status().isNoContent());

        ExamEntity afterDecrease = examRepository.findById(exam.getId()).orElseThrow();
        assertThat(afterDecrease.getReservedSlots()).isEqualTo(3);
        assertThat(afterDecrease.getShortfallSlots()).isZero();
        assertThat(notificationRepository.count()).isEqualTo(notifCountBefore);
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
