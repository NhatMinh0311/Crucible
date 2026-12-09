package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.MarkAllNotificationsReadResponse;
import dev.crucible.learning.api.generated.model.NotificationItem;
import dev.crucible.learning.api.generated.model.NotificationListResponse;
import dev.crucible.learning.domain.*;
import dev.crucible.learning.infrastructure.persistence.ClassMemberRepository;
import dev.crucible.learning.infrastructure.persistence.EmailOutboxRepository;
import dev.crucible.learning.infrastructure.persistence.NotificationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.ZoneOffset;
import java.util.*;

/**
 * Quản lý thông báo trong ứng dụng và hàng đợi email theo ngôn ngữ người nhận
 * (L15, P05, AC-P2.4, BR-M3.24, CR-DOC-11 mục 8.2).
 */
@Service
public class NotificationService {

    private static final String NOTIFICATION_NOT_FOUND_MESSAGE = "Không tìm thấy thông báo";

    private final NotificationRepository notificationRepository;
    private final EmailOutboxRepository emailOutboxRepository;
    private final ClassMemberRepository classMemberRepository;
    private final NotificationTemplateRenderer templateRenderer;

    public NotificationService(NotificationRepository notificationRepository,
                               EmailOutboxRepository emailOutboxRepository,
                               ClassMemberRepository classMemberRepository,
                               NotificationTemplateRenderer templateRenderer) {
        this.notificationRepository = notificationRepository;
        this.emailOutboxRepository = emailOutboxRepository;
        this.classMemberRepository = classMemberRepository;
        this.templateRenderer = templateRenderer;
    }

    /**
     * Ghi nhận thông báo trong ứng dụng (nếu có {@code userId}) và đẩy email vào {@code email_outbox}
     * (nếu loại sự kiện gửi email theo CR-DOC-11 mục 8.2) trong cùng transaction nghiệp vụ.
     */
    @Transactional
    public boolean dispatch(UUID userId,
                            String recipientEmail,
                            String recipientLocale,
                            NotificationType type,
                            Map<String, String> params,
                            String linkPath,
                            String dedupKey) {
        String normalizedLocale = NotificationTemplateRenderer.normalizeLocale(recipientLocale);
        Map<String, String> safeParams = params != null ? new LinkedHashMap<>(params) : Map.of();
        boolean created = false;

        if (userId != null) {
            if (dedupKey != null && notificationRepository.existsByUserIdAndDedupKey(userId, dedupKey)) {
                return false;
            }
            NotificationEntity entity = new NotificationEntity(userId, type, safeParams, linkPath, dedupKey);
            notificationRepository.save(entity);
            created = true;
        }

        if (type.isSendEmail() && recipientEmail != null && !recipientEmail.isBlank()) {
            EmailOutboxEntity email = new EmailOutboxEntity(recipientEmail.trim(), normalizedLocale, type, safeParams);
            emailOutboxRepository.save(email);
            created = true;
        }
        return created;
    }

    /**
     * Phát thông báo và email (bài tập mới) tới toàn bộ sinh viên trong lớp theo {@code locale} của từng người.
     */
    @Transactional
    public void notifyAssignmentCreated(ClassEntity clazz, AssignmentEntity assignment) {
        List<ClassMemberEntity> students = classMemberRepository.findByClazzIdAndRole(clazz.getId(), ClassRole.STUDENT);
        if (students.isEmpty()) {
            return;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("className", clazz.getName());
        params.put("assignmentTitle", assignment.getTitle());
        params.put("dueAt", NotificationTemplateRenderer.formatVietnamDateTime(assignment.getDueAt()));
        String linkPath = "/classes/" + clazz.getId();

        for (ClassMemberEntity student : students) {
            dispatch(
                    student.getUserId(),
                    student.getEmail(),
                    student.getLocale(),
                    NotificationType.ASSIGNMENT_CREATED,
                    params,
                    linkPath,
                    null
            );
        }
    }

    /**
     * Phát thông báo và email khi sinh viên được giảng viên cấp gia hạn riêng cho bài tập.
     */
    @Transactional
    public void notifyAssignmentExtensionGranted(ClassEntity clazz,
                                                 AssignmentEntity assignment,
                                                 ClassMemberEntity student,
                                                 AssignmentExtensionEntity extension) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("className", clazz.getName());
        params.put("assignmentTitle", assignment.getTitle());
        params.put("extendedDueAt", NotificationTemplateRenderer.formatVietnamDateTime(extension.getExtendedDueAt()));
        params.put("reason", extension.getReason());
        String linkPath = "/classes/" + clazz.getId();

        dispatch(
                student.getUserId(),
                student.getEmail(),
                student.getLocale(),
                NotificationType.ASSIGNMENT_EXTENSION_GRANTED,
                params,
                linkPath,
                null
        );
    }

    @Transactional(readOnly = true)
    public NotificationListResponse listNotifications(UUID userId,
                                                      String userLocale,
                                                      boolean unreadOnly,
                                                      int page,
                                                      int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        PageRequest pageable = PageRequest.of(safePage, safeSize);

        Page<NotificationEntity> resultPage = unreadOnly
                ? notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(userId, pageable)
                : notificationRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable);

        long unreadCount = notificationRepository.countByUserIdAndReadFalse(userId);
        List<NotificationItem> items = resultPage.getContent().stream()
                .map(n -> toItem(n, userLocale))
                .toList();

        return new NotificationListResponse(
                items,
                Math.toIntExact(unreadCount),
                safePage,
                safeSize,
                Math.toIntExact(resultPage.getTotalElements())
        );
    }

    @Transactional
    public NotificationItem markAsRead(UUID notificationId, UUID userId, String userLocale) {
        NotificationEntity entity = notificationRepository.findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> ProblemException.notFound(NOTIFICATION_NOT_FOUND_MESSAGE));
        if (!entity.isRead()) {
            entity.setRead(true);
            entity = notificationRepository.save(entity);
        }
        return toItem(entity, userLocale);
    }

    @Transactional
    public MarkAllNotificationsReadResponse markAllAsRead(UUID userId) {
        int updated = notificationRepository.markAllAsReadByUserId(userId);
        return new MarkAllNotificationsReadResponse(updated);
    }

    private NotificationItem toItem(NotificationEntity entity, String locale) {
        Map<String, String> params = entity.getParams() != null ? entity.getParams() : Map.of();
        NotificationTemplateRenderer.RenderedMessage rendered = templateRenderer.render(
                entity.getType(), locale, params
        );
        NotificationItem item = new NotificationItem(
                entity.getId(),
                entity.getType().name(),
                entity.getTitleKey(),
                entity.getBodyKey(),
                rendered.title(),
                rendered.body(),
                params,
                entity.isRead(),
                entity.getCreatedAt().atOffset(ZoneOffset.UTC)
        );
        item.setLinkPath(entity.getLinkPath());
        return item;
    }
}
