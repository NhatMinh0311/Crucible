package dev.crucible.learning;

import dev.crucible.learning.application.DeadlineReminderTask;
import dev.crucible.learning.application.EmailOutboxSenderTask;
import dev.crucible.learning.domain.*;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp thông báo trong ứng dụng (L15), hàng đợi email outbox song ngữ vi/en
 * (P05, AC-P2.4, BR-M3.24), thử lại lỗi SMTP và nhắc hạn 24h chống trùng lặp trên PostgreSQL 18.6.
 */
@SpringBootTest(properties = {
        "crucible.events.relay-interval=1h",
        "crucible.assignments.auto-submit-interval=1h",
        "crucible.notifications.email-send-interval=1h",
        "crucible.notifications.deadline-reminder-interval=1h",
        "crucible.notifications.max-email-retries=3",
        "crucible.exams.lifecycle-interval=1h",
        "crucible.exams.auto-submit-interval=1h"
})
@Import(TestcontainersConfiguration.class)
class NotificationIntegrationTest {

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
    private NotificationRepository notificationRepository;
    @Autowired
    private EmailOutboxRepository emailOutboxRepository;
    @Autowired
    private EmailOutboxSenderTask emailOutboxSenderTask;
    @Autowired
    private DeadlineReminderTask deadlineReminderTask;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private QuotaApi quotaApi;
    @MockitoBean
    private CapacityApi capacityApi;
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
        learningAttemptRepository.deleteAll();
        assignmentExtensionRepository.deleteAll();
        assignmentRepository.deleteAll();
        publishedLabRepository.deleteAll();
        classMemberRepository.deleteAll();
        classRepository.deleteAll();
        jdbcTemplate.execute("DELETE FROM crucible_inbox");
        jdbcTemplate.execute("DELETE FROM crucible_inbox_sequence");
        reset(quotaApi, capacityApi, attemptsApi, labsApi, mailSender);

        when(quotaApi.getQuotaAccount(any())).thenReturn(ResponseEntity.ok(
                new QuotaAccount("instructor:default", 6000, 100, 120, 2, OffsetDateTime.now())
                        .allocatedWeeklyMinutes(1200)
        ));
        when(capacityApi.getCapacity(any(), any(), any())).thenReturn(ResponseEntity.ok(
                new GetCapacity200Response(Profile.SMALL, 100, 20, 80)
        ));
    }

    @Test
    @DisplayName("AC_P2_4 BR_M3_24 L15: Giao bài tập phát thông báo & email đúng ngôn ngữ vi/en của từng sinh viên và chỉ gửi tới người dùng hợp lệ")
    void createAssignment_dispatchesLocalizedNotificationsAndEmails_AC_P2_4_BR_M3_24() throws Exception {
        UUID instructorId = UUID.randomUUID();
        UUID studentViId = UUID.randomUUID();
        UUID studentEnId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();

        publishedLabRepository.save(new PublishedLabEntity(
                UUID.randomUUID(), labId, 1, "nginx-basic", "Cấu hình Nginx", BigDecimal.valueOf(100), 3, "img", "small", Instant.now()
        ));

        ClassEntity clazz = classRepository.save(new ClassEntity(
                "IT4060-NOTIF", "Hệ điều hành Linux", "2026.1", instructorId, 1200, 30
        ));
        classMemberRepository.save(new ClassMemberEntity(clazz, instructorId, ClassRole.INSTRUCTOR, null, "GV", "gv@hust.edu.vn"));

        ClassMemberEntity svVi = new ClassMemberEntity(clazz, studentViId, ClassRole.STUDENT, "20220001", "Nguyễn Văn A", "sv.vi@sis.hust.edu.vn");
        svVi.setLocale("vi");
        classMemberRepository.save(svVi);

        ClassMemberEntity svEn = new ClassMemberEntity(clazz, studentEnId, ClassRole.STUDENT, "20220002", "Alice Nguyen", "sv.en@sis.hust.edu.vn");
        svEn.setLocale("en");
        classMemberRepository.save(svEn);

        // Sinh viên chưa đăng nhập lần đầu (userId == null) vẫn nhận email outbox mặc định vi, không tạo bản ghi notifications
        ClassMemberEntity svPending = new ClassMemberEntity(clazz, null, ClassRole.STUDENT, "20220003", "Pending Student", "sv.pending@sis.hust.edu.vn");
        classMemberRepository.save(svPending);

        String dueAt = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        String createBody = String.format("""
                {
                  "labId": "%s",
                  "title": "Bài tập tuần 4",
                  "dueAt": "%s",
                  "maxAttempts": 2,
                  "latePolicy": "REJECT"
                }
                """, labId, dueAt);

        mockMvc.perform(post("/v1/classes/{classId}/assignments", clazz.getId())
                        .with(userJwt(instructorId, "gv@hust.edu.vn", "vi", "INSTRUCTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.saved").value(true));

        // 2 sinh viên đã liên kết có thông báo trong ứng dụng; 3 sinh viên có email trong outbox
        assertThat(notificationRepository.count()).isEqualTo(2);
        List<EmailOutboxEntity> pendingEmails = emailOutboxRepository.findAll();
        assertThat(pendingEmails).hasSize(3);
        assertThat(pendingEmails)
                .extracting(EmailOutboxEntity::getRecipientEmail, EmailOutboxEntity::getLocale, EmailOutboxEntity::getStatus)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("sv.vi@sis.hust.edu.vn", "vi", EmailOutboxStatus.PENDING),
                        org.assertj.core.groups.Tuple.tuple("sv.en@sis.hust.edu.vn", "en", EmailOutboxStatus.PENDING),
                        org.assertj.core.groups.Tuple.tuple("sv.pending@sis.hust.edu.vn", "vi", EmailOutboxStatus.PENDING)
                );

        // Chạy tác vụ gửi email outbox -> kiểm tra nội dung email tiếng Việt và tiếng Anh
        int sent = emailOutboxSenderTask.processPendingEmails();
        assertThat(sent).isEqualTo(3);

        ArgumentCaptor<SimpleMailMessage> mailCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(3)).send(mailCaptor.capture());

        SimpleMailMessage viMail = mailCaptor.getAllValues().stream()
                .filter(m -> m.getTo() != null && "sv.vi@sis.hust.edu.vn".equals(m.getTo()[0]))
                .findFirst().orElseThrow();
        SimpleMailMessage enMail = mailCaptor.getAllValues().stream()
                .filter(m -> m.getTo() != null && "sv.en@sis.hust.edu.vn".equals(m.getTo()[0]))
                .findFirst().orElseThrow();

        assertThat(viMail.getSubject()).isEqualTo("[Crucible] Bài tập mới: Bài tập tuần 4");
        assertThat(viMail.getText()).contains("Lớp Hệ điều hành Linux vừa có bài tập mới");

        assertThat(enMail.getSubject()).isEqualTo("[Crucible] New assignment: Bài tập tuần 4");
        assertThat(enMail.getText()).contains("Class Hệ điều hành Linux has a new assignment");

        assertThat(emailOutboxRepository.findAll())
                .allSatisfy(e -> {
                    assertThat(e.getStatus()).isEqualTo(EmailOutboxStatus.SENT);
                    assertThat(e.getSentAt()).isNotNull();
                });

        // Kiểm tra API đọc & đánh dấu đã đọc thông báo của SV EN và phân quyền người ngoài
        mockMvc.perform(get("/v1/notifications")
                        .with(userJwt(studentEnId, "sv.en@sis.hust.edu.vn", "en", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1))
                .andExpect(jsonPath("$.items[0].title").value("[Crucible] New assignment: Bài tập tuần 4"))
                .andExpect(jsonPath("$.items[0].isRead").value(false));

        UUID enNotifId = notificationRepository.findAll().stream()
                .filter(n -> n.getUserId().equals(studentEnId))
                .findFirst().orElseThrow().getId();

        // SV VI không thể đánh dấu thông báo của SV EN -> nhận 404 cùng thông điệp với ID không tồn tại
        mockMvc.perform(patch("/v1/notifications/{id}/read", enNotifId)
                        .with(userJwt(studentViId, "sv.vi@sis.hust.edu.vn", "vi", "STUDENT")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Không tìm thấy thông báo"));

        mockMvc.perform(patch("/v1/notifications/{id}/read", enNotifId)
                        .with(userJwt(studentEnId, "sv.en@sis.hust.edu.vn", "en", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isRead").value(true));

        mockMvc.perform(post("/v1/notifications/read-all")
                        .with(userJwt(studentViId, "sv.vi@sis.hust.edu.vn", "vi", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1));
    }

    @Test
    @DisplayName("L15 CR-MOD-M3: Khi SMTP lỗi, email_outbox tăng retry_count và chuyển FAILED sau khi đạt ngưỡng maxRetries")
    void emailOutbox_retriesAndMarksFailedAfterMaxRetries() {
        EmailOutboxEntity outbox = emailOutboxRepository.save(new EmailOutboxEntity(
                "sv@sis.hust.edu.vn",
                "vi",
                NotificationType.ASSIGNMENT_CREATED,
                java.util.Map.of("className", "OS", "assignmentTitle", "BT1", "dueAt", "20/12/2026 23:59")
        ));

        doThrow(new MailSendException("SMTP unavailable")).when(mailSender).send(any(SimpleMailMessage.class));

        // Lần 1 & 2 vẫn PENDING, retry_count tăng dần
        assertThat(emailOutboxSenderTask.processPendingEmails()).isZero();
        EmailOutboxEntity after1 = emailOutboxRepository.findById(outbox.getId()).orElseThrow();
        assertThat(after1.getRetryCount()).isEqualTo(1);
        assertThat(after1.getStatus()).isEqualTo(EmailOutboxStatus.PENDING);

        assertThat(emailOutboxSenderTask.processPendingEmails()).isZero();
        EmailOutboxEntity after2 = emailOutboxRepository.findById(outbox.getId()).orElseThrow();
        assertThat(after2.getRetryCount()).isEqualTo(2);
        assertThat(after2.getStatus()).isEqualTo(EmailOutboxStatus.PENDING);

        // Lần 3 đạt maxRetries=3 -> FAILED
        assertThat(emailOutboxSenderTask.processPendingEmails()).isZero();
        EmailOutboxEntity after3 = emailOutboxRepository.findById(outbox.getId()).orElseThrow();
        assertThat(after3.getRetryCount()).isEqualTo(3);
        assertThat(after3.getStatus()).isEqualTo(EmailOutboxStatus.FAILED);
        assertThat(after3.getLastError()).contains("SMTP unavailable");
    }

    @Test
    @DisplayName("L15: Tác vụ nhắc hạn 24h chỉ gửi cho sinh viên chưa nộp và chống trùng lặp qua dedup_key")
    void deadlineReminderTask_sendsOnceToUnsubmittedStudentsOnly() {
        UUID instructorId = UUID.randomUUID();
        UUID unsubmittedId = UUID.randomUUID();
        UUID submittedId = UUID.randomUUID();
        UUID extendedId = UUID.randomUUID();
        UUID labId = UUID.randomUUID();

        ClassEntity clazz = classRepository.save(new ClassEntity(
                "IT4060-REMIND", "Hệ điều hành", "2026.1", instructorId, 1200, 30
        ));
        classMemberRepository.save(new ClassMemberEntity(clazz, unsubmittedId, ClassRole.STUDENT, "20220010", "Chưa nộp", "chuanop@sis.hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, submittedId, ClassRole.STUDENT, "20220011", "Đã nộp", "danop@sis.hust.edu.vn"));
        classMemberRepository.save(new ClassMemberEntity(clazz, extendedId, ClassRole.STUDENT, "20220012", "Có gia hạn", "giahan@sis.hust.edu.vn"));

        AssignmentEntity dueSoon = assignmentRepository.save(new AssignmentEntity(
                clazz.getId(), labId, null, "Bài tập sắp hết hạn", null,
                Instant.now().plus(12, ChronoUnit.HOURS), 2, LatePolicy.REJECT, BigDecimal.ZERO, 0
        ));

        // Sinh viên có gia hạn riêng 3 ngày sau -> chưa nằm trong khung 24h sắp hết hạn nên không bị nhắc sớm
        assignmentExtensionRepository.save(new AssignmentExtensionEntity(
                dueSoon.getId(), extendedId, Instant.now().plus(3, ChronoUnit.DAYS), "Gia hạn ốm", instructorId
        ));

        LearningAttemptEntity submittedAttempt = new LearningAttemptEntity(
                UUID.randomUUID(), UUID.randomUUID(), submittedId, clazz.getId(),
                AttemptContextType.ASSIGNMENT, "assignment:" + dueSoon.getId(), dueSoon.getId(), labId, null, 1
        );
        submittedAttempt.setState(LearningAttemptState.SUBMITTED);
        learningAttemptRepository.save(submittedAttempt);

        // Chạy 2 lần liên tiếp -> lần 1 gửi 1, lần 2 gửi 0 (chống trùng dedup_key), không tạo email
        assertThat(deadlineReminderTask.dispatchUpcomingAssignmentReminders()).isEqualTo(1);
        assertThat(deadlineReminderTask.dispatchUpcomingAssignmentReminders()).isEqualTo(0);

        List<NotificationEntity> allNotifs = notificationRepository.findAll();
        assertThat(allNotifs).hasSize(1);
        assertThat(allNotifs.getFirst().getUserId()).isEqualTo(unsubmittedId);
        assertThat(allNotifs.getFirst().getType()).isEqualTo(NotificationType.ASSIGNMENT_DUE_SOON);
        assertThat(emailOutboxRepository.count()).isZero();
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor userJwt(
            UUID userId, String email, String locale, String... roles) {
        List<GrantedAuthority> authorities = java.util.Arrays.stream(roles)
                .map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
        return jwt()
                .jwt(builder -> builder
                        .subject(userId.toString())
                        .claim("email", email)
                        .claim("name", email)
                        .claim("locale", locale))
                .authorities(authorities);
    }
}
