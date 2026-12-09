package dev.crucible.learning.application;

import dev.crucible.learning.domain.NotificationType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kiểm thử đơn vị bộ mẫu thông báo & email song ngữ vi/en (P05, AC-P2.1, AC-P2.4, BR-M3.24).
 */
class NotificationTemplateRendererTest {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{([a-zA-Z0-9_]+)}}");

    private final NotificationTemplateRenderer renderer = new NotificationTemplateRenderer();

    @Test
    @DisplayName("AC_P2_1 AC_P2_4 BR_M3_24: Toàn bộ 14 loại thông báo đều đủ mẫu vi/en và trùng khớp tập biến thay thế")
    void allNotificationTypes_haveMatchingBilingualTemplatesAndPlaceholders_AC_P2_4_BR_M3_24() {
        for (NotificationType type : NotificationType.values()) {
            NotificationTemplateRenderer.BilingualTemplate tpl = renderer.getTemplate(type);

            assertThat(tpl.titleVi()).as("titleVi of %s", type).isNotBlank();
            assertThat(tpl.bodyVi()).as("bodyVi of %s", type).isNotBlank();
            assertThat(tpl.titleEn()).as("titleEn of %s", type).isNotBlank();
            assertThat(tpl.bodyEn()).as("bodyEn of %s", type).isNotBlank();

            assertThat(extractPlaceholders(tpl.titleVi()))
                    .as("title placeholders of %s", type)
                    .containsExactlyInAnyOrderElementsOf(extractPlaceholders(tpl.titleEn()));
            assertThat(extractPlaceholders(tpl.bodyVi()))
                    .as("body placeholders of %s", type)
                    .containsExactlyInAnyOrderElementsOf(extractPlaceholders(tpl.bodyEn()));
        }
    }

    @Test
    @DisplayName("AC_P2_4 BR_M3_24: Kết xuất thông báo & email theo đúng locale của người nhận (vi, en, fallback vi)")
    void render_interpolatesVariablesAccordingToLocale_AC_P2_4() {
        Map<String, String> vars = Map.of(
                "className", "IT4060 - Hệ điều hành",
                "assignmentTitle", "Bài tập Nginx",
                "dueAt", "20/12/2026 23:59"
        );

        NotificationTemplateRenderer.RenderedMessage vi = renderer.render(
                NotificationType.ASSIGNMENT_CREATED, "vi", vars
        );
        assertThat(vi.title()).isEqualTo("[Crucible] Bài tập mới: Bài tập Nginx");
        assertThat(vi.body()).contains("IT4060 - Hệ điều hành").contains("20/12/2026 23:59");

        NotificationTemplateRenderer.RenderedMessage en = renderer.render(
                NotificationType.ASSIGNMENT_CREATED, "en", vars
        );
        assertThat(en.title()).isEqualTo("[Crucible] New assignment: Bài tập Nginx");
        assertThat(en.body()).contains("Class IT4060 - Hệ điều hành").contains("Vietnam time");

        // Fallback về tiếng Việt khi locale rỗng hoặc không hỗ trợ
        NotificationTemplateRenderer.RenderedMessage fallbackNull = renderer.render(
                NotificationType.ASSIGNMENT_CREATED, null, vars
        );
        NotificationTemplateRenderer.RenderedMessage fallbackFr = renderer.render(
                NotificationType.ASSIGNMENT_CREATED, "fr", vars
        );
        assertThat(fallbackNull.title()).isEqualTo(vi.title());
        assertThat(fallbackFr.title()).isEqualTo(vi.title());
    }

    @Test
    @DisplayName("AC_P2_3: Định dạng thời gian trong mẫu thông báo luôn theo múi giờ Asia/Ho_Chi_Minh (UTC+7)")
    void formatVietnamDateTime_usesHoChiMinhTimezone_AC_P2_3() {
        Instant utcInstant = Instant.parse("2026-12-20T16:59:00Z");
        assertThat(NotificationTemplateRenderer.formatVietnamDateTime(utcInstant))
                .isEqualTo("20/12/2026 23:59");
    }

    private static Set<String> extractPlaceholders(String template) {
        Set<String> keys = new HashSet<>();
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        return keys;
    }
}
