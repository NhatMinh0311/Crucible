package dev.crucible.learning.application;

import dev.crucible.learning.domain.NotificationType;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Map;

/**
 * Bộ mẫu thông báo trong ứng dụng và email song ngữ tiếng Việt ({@code vi}) / tiếng Anh ({@code en})
 * theo {@code locale} của người nhận (AC-P2.1, AC-P2.4, BR-M3.24, CR-DOC-11 mục 8.2).
 */
@Component
public class NotificationTemplateRenderer {

    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(VIETNAM_ZONE);

    public record RenderedMessage(String title, String body) {
    }

    public record BilingualTemplate(String titleVi, String bodyVi, String titleEn, String bodyEn) {
    }

    private static final Map<NotificationType, BilingualTemplate> TEMPLATES = buildTemplates();

    private static Map<NotificationType, BilingualTemplate> buildTemplates() {
        Map<NotificationType, BilingualTemplate> map = new EnumMap<>(NotificationType.class);

        map.put(NotificationType.ASSIGNMENT_CREATED, new BilingualTemplate(
                "[Crucible] Bài tập mới: {{assignmentTitle}}",
                "Lớp {{className}} vừa có bài tập mới \"{{assignmentTitle}}\". Hạn nộp: {{dueAt}} (giờ Việt Nam).",
                "[Crucible] New assignment: {{assignmentTitle}}",
                "Class {{className}} has a new assignment \"{{assignmentTitle}}\". Due: {{dueAt}} (Vietnam time)."
        ));

        map.put(NotificationType.ASSIGNMENT_DUE_SOON, new BilingualTemplate(
                "[Crucible] Nhắc hạn nộp bài tập: {{assignmentTitle}}",
                "Bài tập \"{{assignmentTitle}}\" của lớp {{className}} sẽ hết hạn vào {{dueAt}} (còn dưới 24 giờ).",
                "[Crucible] Assignment due soon: {{assignmentTitle}}",
                "Assignment \"{{assignmentTitle}}\" in class {{className}} is due at {{dueAt}} (less than 24 hours left)."
        ));

        map.put(NotificationType.ASSIGNMENT_EXTENSION_GRANTED, new BilingualTemplate(
                "[Crucible] Gia hạn riêng cho bài tập: {{assignmentTitle}}",
                "Bạn được gia hạn riêng cho bài tập \"{{assignmentTitle}}\" (lớp {{className}}) tới {{extendedDueAt}}. Lý do: {{reason}}.",
                "[Crucible] Personal extension granted: {{assignmentTitle}}",
                "You were granted a personal extension for \"{{assignmentTitle}}\" (class {{className}}) until {{extendedDueAt}}. Reason: {{reason}}."
        ));

        map.put(NotificationType.EXAM_SCHEDULED, new BilingualTemplate(
                "[Crucible] Lịch thi mới: {{examTitle}}",
                "Lớp {{className}} đã lên lịch kỳ thi \"{{examTitle}}\" từ {{startTime}} đến {{endTime}} (giờ Việt Nam).",
                "[Crucible] Exam scheduled: {{examTitle}}",
                "Class {{className}} scheduled exam \"{{examTitle}}\" from {{startTime}} to {{endTime}} (Vietnam time)."
        ));

        map.put(NotificationType.EXAM_STARTING_SOON, new BilingualTemplate(
                "[Crucible] Nhắc lịch thi sau 24 giờ: {{examTitle}}",
                "Kỳ thi \"{{examTitle}}\" của lớp {{className}} sẽ bắt đầu lúc {{startTime}} (giờ Việt Nam).",
                "[Crucible] Exam starting within 24 hours: {{examTitle}}",
                "Exam \"{{examTitle}}\" in class {{className}} starts at {{startTime}} (Vietnam time)."
        ));

        map.put(NotificationType.EXAM_RESERVATION_SHORTFALL, new BilingualTemplate(
                "[Crucible] Cảnh báo thiếu chỗ đặt trước: {{examTitle}}",
                "Kỳ thi \"{{examTitle}}\" (lớp {{className}}) thiếu {{shortfallSlots}} chỗ đặt trước sau khi sĩ số lớp tăng (lý do: {{reason}}).",
                "[Crucible] Reservation shortfall warning: {{examTitle}}",
                "Exam \"{{examTitle}}\" (class {{className}}) is short {{shortfallSlots}} reserved slots after enrollment increased (reason: {{reason}})."
        ));

        map.put(NotificationType.EXAM_RESCHEDULE_SHORTFALL, new BilingualTemplate(
                "[Crucible] Kỳ thi không đủ sức chứa khi đổi giờ: {{examTitle}}",
                "Không thể đổi giờ kỳ thi \"{{examTitle}}\" (lớp {{className}}) do thiếu sức chứa trong khung giờ mới.",
                "[Crucible] Insufficient capacity for exam reschedule: {{examTitle}}",
                "Could not reschedule exam \"{{examTitle}}\" (class {{className}}) due to insufficient capacity in the new time window."
        ));

        map.put(NotificationType.EXAM_EXTRA_TIME_GRANTED, new BilingualTemplate(
                "[Crucible] Bạn được cộng {{minutes}} phút thi",
                "Giảng viên đã cộng {{minutes}} phút cho lượt thi \"{{examTitle}}\" của bạn. Lý do: {{reason}}.",
                "[Crucible] You received {{minutes}} extra exam minutes",
                "Your instructor granted {{minutes}} extra minutes for exam \"{{examTitle}}\". Reason: {{reason}}."
        ));

        map.put(NotificationType.EXAM_GRADES_PUBLISHED, new BilingualTemplate(
                "[Crucible] Đã công bố điểm kỳ thi: {{examTitle}}",
                "Điểm kỳ thi \"{{examTitle}}\" (lớp {{className}}) đã được công bố. Bạn có thể xem điểm từng bước, bản ghi phiên và gửi phúc khảo trước {{regradeDeadline}}.",
                "[Crucible] Exam grades published: {{examTitle}}",
                "Grades for exam \"{{examTitle}}\" (class {{className}}) are published. You can view step scores, your recording, and submit a regrade request before {{regradeDeadline}}."
        ));

        map.put(NotificationType.INCIDENT_REPORT_DECIDED, new BilingualTemplate(
                "[Crucible] Kết luận biên bản kỳ thi: {{examTitle}}",
                "Biên bản liên quan tới bài thi \"{{examTitle}}\" có kết luận {{conclusion}}. Lý do: {{reason}}.",
                "[Crucible] Exam incident report decision: {{examTitle}}",
                "An incident report for exam \"{{examTitle}}\" has conclusion {{conclusion}}. Reason: {{reason}}."
        ));

        map.put(NotificationType.REGRADE_DECIDED, new BilingualTemplate(
                "[Crucible] Kết quả phúc khảo kỳ thi: {{examTitle}}",
                "Yêu cầu phúc khảo kỳ thi \"{{examTitle}}\" đã có kết quả ({{status}}): điểm mới {{newScore}}. Phản hồi: {{reason}}.",
                "[Crucible] Exam regrade result: {{examTitle}}",
                "Your regrade request for exam \"{{examTitle}}\" has been resolved ({{status}}): new score {{newScore}}. Response: {{reason}}."
        ));

        map.put(NotificationType.REGRADE_SUBMITTED, new BilingualTemplate(
                "[Crucible] Yêu cầu phúc khảo mới: {{examTitle}}",
                "Sinh viên {{studentName}} vừa gửi yêu cầu phúc khảo cho kỳ thi \"{{examTitle}}\" (lớp {{className}}).",
                "[Crucible] New regrade request: {{examTitle}}",
                "Student {{studentName}} submitted a regrade request for exam \"{{examTitle}}\" (class {{className}})."
        ));

        map.put(NotificationType.INCIDENT_PROPOSED, new BilingualTemplate(
                "[Crucible] Đề xuất biên bản từ trợ giảng: {{examTitle}}",
                "Trợ giảng đề xuất biên bản ({{conclusion}}) cho sinh viên {{studentName}} trong kỳ thi \"{{examTitle}}\".",
                "[Crucible] Incident report proposed by TA: {{examTitle}}",
                "A teaching assistant proposed an incident report ({{conclusion}}) for student {{studentName}} in exam \"{{examTitle}}\"."
        ));

        map.put(NotificationType.EXTRA_TIME_PROPOSED, new BilingualTemplate(
                "[Crucible] Đề xuất cộng giờ thi từ trợ giảng: {{examTitle}}",
                "Trợ giảng đề xuất cộng {{minutes}} phút cho sinh viên {{studentName}} trong kỳ thi \"{{examTitle}}\". Lý do: {{reason}}.",
                "[Crucible] Extra time proposed by TA: {{examTitle}}",
                "A teaching assistant proposed {{minutes}} extra minutes for student {{studentName}} in exam \"{{examTitle}}\". Reason: {{reason}}."
        ));

        return Map.copyOf(map);
    }

    public static String normalizeLocale(String locale) {
        return "en".equalsIgnoreCase(locale) ? "en" : "vi";
    }

    public static String formatVietnamDateTime(Instant instant) {
        if (instant == null) {
            return "";
        }
        return DATE_TIME_FORMATTER.format(instant);
    }

    public BilingualTemplate getTemplate(NotificationType type) {
        BilingualTemplate template = TEMPLATES.get(type);
        if (template == null) {
            throw new IllegalArgumentException("Chưa khai báo mẫu thông báo cho loại: " + type);
        }
        return template;
    }

    public RenderedMessage render(NotificationType type, String locale, Map<String, String> variables) {
        BilingualTemplate tpl = getTemplate(type);
        boolean english = "en".equals(normalizeLocale(locale));
        String titleTemplate = english ? tpl.titleEn() : tpl.titleVi();
        String bodyTemplate = english ? tpl.bodyEn() : tpl.bodyVi();
        return new RenderedMessage(
                interpolate(titleTemplate, variables),
                interpolate(bodyTemplate, variables)
        );
    }

    public RenderedMessage renderByKey(String templateKey, String locale, Map<String, String> variables) {
        NotificationType type = NotificationType.valueOf(templateKey);
        return render(type, locale, variables);
    }

    private static String interpolate(String template, Map<String, String> variables) {
        if (template == null || variables == null || variables.isEmpty()) {
            return template != null ? template : "";
        }
        String result = template;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            String value = entry.getValue() != null ? entry.getValue() : "";
            result = result.replace("{{" + entry.getKey() + "}}", value);
        }
        return result;
    }
}
