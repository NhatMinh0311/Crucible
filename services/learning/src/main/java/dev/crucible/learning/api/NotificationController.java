package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.NotificationsApi;
import dev.crucible.learning.api.generated.model.MarkAllNotificationsReadResponse;
import dev.crucible.learning.api.generated.model.NotificationItem;
import dev.crucible.learning.api.generated.model.NotificationListResponse;
import dev.crucible.learning.application.NotificationService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class NotificationController implements NotificationsApi {

    private final NotificationService notificationService;
    private final UserContext userContext;

    public NotificationController(NotificationService notificationService, UserContext userContext) {
        this.notificationService = notificationService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<NotificationListResponse> listNotifications(Boolean unreadOnly, Integer page, Integer size) {
        UUID userId = userContext.requireUserId();
        String locale = userContext.getLocale();
        boolean onlyUnread = Boolean.TRUE.equals(unreadOnly);
        int pageNum = page != null ? page : 0;
        int pageSize = size != null ? size : 20;
        return ResponseEntity.ok(notificationService.listNotifications(userId, locale, onlyUnread, pageNum, pageSize));
    }

    @Override
    public ResponseEntity<NotificationItem> markNotificationRead(UUID notificationId) {
        UUID userId = userContext.requireUserId();
        String locale = userContext.getLocale();
        return ResponseEntity.ok(notificationService.markAsRead(notificationId, userId, locale));
    }

    @Override
    public ResponseEntity<MarkAllNotificationsReadResponse> markAllNotificationsRead() {
        UUID userId = userContext.requireUserId();
        return ResponseEntity.ok(notificationService.markAllAsRead(userId));
    }
}
