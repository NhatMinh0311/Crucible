package dev.crucible.learning.api;

import dev.crucible.learning.application.NotificationService;
import dev.crucible.learning.application.NotificationTemplateRenderer;
import dev.crucible.learning.domain.NotificationEntity;
import dev.crucible.learning.domain.NotificationType;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.EmailOutboxRepository;
import dev.crucible.learning.infrastructure.persistence.NotificationRepository;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class NotificationControllerTest {

    private MockMvc mockMvc;

    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private EmailOutboxRepository emailOutboxRepository;
    @Mock
    private ClassMemberRepository classMemberRepository;
    @Mock
    private UserContext userContext;

    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        NotificationService service = new NotificationService(
                notificationRepository,
                emailOutboxRepository,
                classMemberRepository,
                new NotificationTemplateRenderer()
        );
        NotificationController controller = new NotificationController(service, userContext);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("GET /v1/notifications trả danh sách thông báo theo đúng ngôn ngữ locale trong token (L15, AC-P2.4)")
    void listNotifications_rendersByUserLocale_AC_P2_4() throws Exception {
        UUID notifId = UUID.randomUUID();
        NotificationEntity entity = new NotificationEntity(
                userId,
                NotificationType.ASSIGNMENT_CREATED,
                Map.of(
                        "className", "OS 2026",
                        "assignmentTitle", "Lab 1",
                        "dueAt", "20/12/2026 23:59"
                ),
                "/classes/" + UUID.randomUUID(),
                null
        );
        entity.setId(notifId);

        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.getLocale()).thenReturn("en");
        when(notificationRepository.findByUserIdOrderByCreatedAtDesc(eq(userId), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(entity), PageRequest.of(0, 30), 1));
        when(notificationRepository.countByUserIdAndReadFalse(userId)).thenReturn(1L);

        mockMvc.perform(get("/v1/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(notifId.toString()))
                .andExpect(jsonPath("$.items[0].type").value("ASSIGNMENT_CREATED"))
                .andExpect(jsonPath("$.items[0].title").value("[Crucible] New assignment: Lab 1"))
                .andExpect(jsonPath("$.items[0].isRead").value(false));
    }

    @Test
    @DisplayName("PATCH /v1/notifications/{id}/read trả 404 NOT_FOUND cùng thông điệp cho thông báo không thuộc người dùng (CR-DOC-03 mục 3.2)")
    void markNotificationRead_otherUserOrMissing_returns404() throws Exception {
        UUID notifId = UUID.randomUUID();
        when(userContext.requireUserId()).thenReturn(userId);
        when(userContext.getLocale()).thenReturn("vi");
        when(notificationRepository.findByIdAndUserId(notifId, userId)).thenReturn(Optional.empty());

        mockMvc.perform(patch("/v1/notifications/{notificationId}/read", notifId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Không tìm thấy thông báo"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    @DisplayName("POST /v1/notifications/read-all đánh dấu tất cả thông báo chưa đọc của người dùng (L15)")
    void markAllNotificationsRead_returnsUpdatedCount() throws Exception {
        when(userContext.requireUserId()).thenReturn(userId);
        when(notificationRepository.markAllAsReadByUserId(userId)).thenReturn(4);

        mockMvc.perform(post("/v1/notifications/read-all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(4));
    }
}
