package dev.crucible.learning;

import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.content.generated.AttemptsApi;
import dev.crucible.learning.infrastructure.content.generated.LabsApi;
import dev.crucible.learning.infrastructure.content.generated.model.LabSummary;
import dev.crucible.learning.infrastructure.persistence.*;
import dev.crucible.learning.infrastructure.runtime.generated.CapacityApi;
import dev.crucible.learning.infrastructure.runtime.generated.QuotaApi;
import dev.crucible.learning.infrastructure.runtime.generated.ReservationsApi;
import dev.crucible.learning.infrastructure.runtime.generated.model.Reservation;
import dev.crucible.learning.infrastructure.runtime.generated.model.ReservationCreate;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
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
 * Kiểm thử tích hợp tham số hệ thống M3 trên PostgreSQL 18.6
 * (P04, AC-P1.1–AC-P1.4, BR-M3.23, CR-DOC-03 mục 3.6).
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
class SettingsIntegrationTest {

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
    private SettingRepository settingRepository;
    @Autowired
    private SettingHistoryRepository settingHistoryRepository;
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
        examTimeAdjustmentRepository.deleteAll();
        learningAttemptRepository.deleteAll();
        examRepository.deleteAll();
        publishedLabRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        settingHistoryRepository.deleteAll();
        // Khôi phục 5 tham số mặc định sạch giữa các ca kiểm thử
        for (SettingDefinition def : SettingDefinition.all()) {
            SettingEntity e = new SettingEntity(def.key(), def.defaultValue());
            e.setUpdatedBy(null);
            settingRepository.save(e);
        }
        jdbcTemplate.execute("DELETE FROM crucible_outbox");
        reset(quotaApi, capacityApi, reservationsApi, attemptsApi, labsApi, mailSender);
    }

    @Test
    @DisplayName("AC_P1_1 AC_P1_2 AC_P1_3 BR_M3_23: ADMIN đọc/sửa tham số M3, kiểm tra khoảng, không đổi không ghi lịch sử, lịch sử mới nhất trước")
    void adminReadsUpdatesAndAuditsSettings() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID instructorId = UUID.randomUUID();

        // Vai trò khác ADMIN nhận 403
        mockMvc.perform(get("/v1/settings").with(userJwt(instructorId, "INSTRUCTOR")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // ADMIN đọc đủ 5 tham số mặc định
        mockMvc.perform(get("/v1/settings").with(userJwt(adminId, "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[2].key").value("exam.extraTimeMaxMinutes"))
                .andExpect(jsonPath("$.items[2].value").value(30))
                .andExpect(jsonPath("$.items[2].updatedBy").doesNotExist());

        // Khóa lạ trả 404; ngoài khoảng hoặc thập phân trả 422 SETTING_OUT_OF_RANGE
        mockMvc.perform(put("/v1/settings/non.existent")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":10}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":121}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SETTING_OUT_OF_RANGE"));

        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":30.5}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SETTING_OUT_OF_RANGE"));

        // Sửa bằng giá trị hiện hành (30) không ghi lịch sử
        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(30));
        assertThat(settingHistoryRepository.count()).isZero();

        // Sửa 30 -> 45, rồi 45 -> 60 -> ghi 2 bản ghi lịch sử, mới nhất trước
        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":45}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(45))
                .andExpect(jsonPath("$.updatedBy").value(adminId.toString()));

        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":60}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(60));

        mockMvc.perform(get("/v1/settings/exam.extraTimeMaxMinutes/history?page=0&size=10")
                        .with(userJwt(adminId, "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].oldValue").value(45))
                .andExpect(jsonPath("$.items[0].newValue").value(60))
                .andExpect(jsonPath("$.items[0].changedBy").value(adminId.toString()))
                .andExpect(jsonPath("$.items[1].oldValue").value(30))
                .andExpect(jsonPath("$.items[1].newValue").value(45));
    }

    @Test
    @DisplayName("AC_P1_2 AC_P1_4: Kỳ thi lên lịch mới nhận tham số mới ngay lập tức; kỳ thi đã lên lịch giữ nguyên tham số cũ")
    void examSnapshotsSettingsAtScheduleTime() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID instructorId = UUID.randomUUID();
        UUID studentId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        ClassEntity clazz = new ClassEntity();
        clazz.setId(UUID.randomUUID());
        clazz.setCode("IT4010-20261");
        clazz.setName("Hệ điều hành nâng cao");
        clazz.setSemester("2026.1");
        clazz.setLeadInstructorId(instructorId);
        clazz.setQuotaAccountRef("class:" + clazz.getId());
        clazz.setWeeklyMinutes(1200);
        clazz.setMaxConcurrentSessions(30);
        classRepository.save(clazz);

        ClassMemberEntity inst = new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, "gv@hust.edu.vn", "Giảng viên", null);
        classMemberRepository.save(inst);

        ClassMemberEntity stu = new ClassMemberEntity(clazz, studentId, ClassRole.STUDENT, "sv1@hust.edu.vn", "Sinh viên 1", "20220001");
        classMemberRepository.save(stu);

        LabSummary summary = new LabSummary();
        summary.setLabId(labId);
        summary.setVersionId(versionId);
        summary.setVersion(1);
        summary.setSlug("lab-os");
        summary.setTitle("Lab OS");
        summary.setMaxScore(BigDecimal.valueOf(100));
        summary.setStepCount(3);
        summary.setImage("ubuntu-nginx");
        summary.setProfile(LabSummary.ProfileEnum.SMALL);
        when(labsApi.getLabSummary(labId)).thenReturn(ResponseEntity.ok(summary));

        when(reservationsApi.createReservation(any(UUID.class), any(ReservationCreate.class)))
                .thenAnswer(inv -> {
                    Reservation res = new Reservation();
                    res.setId(UUID.randomUUID());
                    res.setSlots(1);
                    return ResponseEntity.status(201).body(res);
                });

        Instant start1 = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant end1 = start1.plus(90, ChronoUnit.MINUTES);
        Instant entry1 = start1.plus(15, ChronoUnit.MINUTES);

        String body1 = """
                {
                  "labId": "%s",
                  "title": "Kỳ thi A (trước đổi tham số)",
                  "startTime": "%s",
                  "endTime": "%s",
                  "entryDeadline": "%s",
                  "feedbackMode": "DISABLED",
                  "hintsEnabled": false
                }
                """.formatted(labId, start1, end1, entry1);

        MvcResult res1 = mockMvc.perform(post("/v1/classes/" + clazz.getId() + "/exams")
                        .with(userJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body1))
                .andExpect(status().isCreated())
                .andReturn();
        UUID examAId = UUID.fromString(jsonMapper.readTree(res1.getResponse().getContentAsString()).get("id").asText());

        // ADMIN đổi 2 tham số exam.*
        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":60}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/v1/settings/exam.autoCompensationMaxMinutes")
                        .with(userJwt(adminId, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":20}"))
                .andExpect(status().isOk());

        Instant start2 = start1.plus(1, ChronoUnit.DAYS);
        Instant end2 = start2.plus(90, ChronoUnit.MINUTES);
        Instant entry2 = start2.plus(15, ChronoUnit.MINUTES);
        String body2 = """
                {
                  "labId": "%s",
                  "title": "Kỳ thi B (sau đổi tham số)",
                  "startTime": "%s",
                  "endTime": "%s",
                  "entryDeadline": "%s",
                  "feedbackMode": "DISABLED",
                  "hintsEnabled": false
                }
                """.formatted(labId, start2, end2, entry2);

        MvcResult res2 = mockMvc.perform(post("/v1/classes/" + clazz.getId() + "/exams")
                        .with(userJwt(instructorId, "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body2))
                .andExpect(status().isCreated())
                .andReturn();
        UUID examBId = UUID.fromString(jsonMapper.readTree(res2.getResponse().getContentAsString()).get("id").asText());

        ExamEntity examA = examRepository.findById(examAId).orElseThrow();
        ExamEntity examB = examRepository.findById(examBId).orElseThrow();

        // Kỳ thi A giữ nguyên tham số cũ (30, 15); kỳ thi B nhận ngay tham số mới (60, 20)
        assertThat(examA.getExtraTimeMaxMinutes()).isEqualTo(30);
        assertThat(examA.getAutoCompensationMaxMinutes()).isEqualTo(15);
        assertThat(examB.getExtraTimeMaxMinutes()).isEqualTo(60);
        assertThat(examB.getAutoCompensationMaxMinutes()).isEqualTo(20);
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
