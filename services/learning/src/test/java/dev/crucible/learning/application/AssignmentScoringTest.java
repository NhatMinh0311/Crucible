package dev.crucible.learning.application;

import dev.crucible.learning.domain.LatePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kiểm thử đơn vị tính ngày nộp muộn, điểm sau trừ phạt và điểm cao nhất nhiều lượt (AC-L1.4, BR-M3.04).
 */
class AssignmentScoringTest {

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Nộp đúng hạn hoặc trước hạn có late_days = 0 và giữ nguyên điểm")
    void onTimeSubmission_zeroLateDays_keepsFullScore_AC_L1_4() {
        Instant dueAt = Instant.parse("2026-12-15T16:59:00Z");

        assertThat(AssignmentScoringPolicy.calculateLateDays(dueAt.minusSeconds(1), dueAt)).isEqualTo(0);
        assertThat(AssignmentScoringPolicy.calculateLateDays(dueAt, dueAt)).isEqualTo(0);
        assertThat(AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("87.5"), 0, new BigDecimal("0.20")
        )).isEqualByComparingTo("87.50");
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Làm tròn lên số ngày muộn theo mốc 24 giờ (muộn 1 giây = 1 ngày, đúng 24 giờ = 1 ngày, 24h+1s = 2 ngày)")
    void lateDays_roundsUpBy24HourWindows_AC_L1_4() {
        Instant dueAt = Instant.parse("2026-12-15T16:59:00Z");

        assertThat(AssignmentScoringPolicy.calculateLateDays(dueAt.plusSeconds(1), dueAt)).isEqualTo(1);
        assertThat(AssignmentScoringPolicy.calculateLateDays(dueAt.plusSeconds(86_400), dueAt)).isEqualTo(1);
        assertThat(AssignmentScoringPolicy.calculateLateDays(dueAt.plusSeconds(86_401), dueAt)).isEqualTo(2);
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Trừ phạt theo ngày làm tròn 2 chữ số thập phân và không bao giờ âm")
    void finalScore_appliesPenaltyAndFloorsAtZero_AC_L1_4() {
        assertThat(AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("95"), 1, new BigDecimal("0.20")
        )).isEqualByComparingTo("76.00");

        assertThat(AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("83.33"), 1, new BigDecimal("0.15")
        )).isEqualByComparingTo("70.83");

        assertThat(AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("90"), 5, new BigDecimal("0.25")
        )).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("AC_L1_4 BR_M3_04: Điểm bài tập nhiều lượt bằng điểm cao nhất sau trừ phạt từng lượt")
    void multipleAttempts_bestScoreSelectedAfterLatePenalty_AC_L1_4() {
        Instant dueAt = Instant.parse("2026-12-15T16:59:00Z");
        BigDecimal penalty = new BigDecimal("0.20");

        // Lượt 1 đúng hạn: 70 -> 70.00
        BigDecimal attempt1 = AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("70"),
                AssignmentScoringPolicy.calculateLateDays(dueAt.minusSeconds(60), dueAt),
                penalty
        );
        // Lượt 2 muộn 1 ngày: 95 * 0.8 = 76.00 (cao nhất)
        BigDecimal attempt2 = AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("95"),
                AssignmentScoringPolicy.calculateLateDays(dueAt.plusSeconds(3600), dueAt),
                penalty
        );
        // Lượt 3 muộn 2 ngày: 90 * 0.6 = 54.00
        BigDecimal attempt3 = AssignmentScoringPolicy.calculateFinalScore(
                new BigDecimal("90"),
                AssignmentScoringPolicy.calculateLateDays(dueAt.plusSeconds(90_000), dueAt),
                penalty
        );

        BigDecimal best = List.of(attempt1, attempt2, attempt3).stream()
                .max(BigDecimal::compareTo)
                .orElseThrow();
        assertThat(best).isEqualByComparingTo("76.00");
    }

    @Test
    @DisplayName("BR_M3_02: Hạn cơ sở ưu tiên gia hạn riêng và hạn cuối cùng cộng maxLateDays khi ALLOW_LATE")
    void baseDueAndFinalCutoff_respectsExtensionAndLatePolicy_BR_M3_02() {
        Instant dueAt = Instant.parse("2026-12-15T16:59:00Z");
        Instant extendedDueAt = Instant.parse("2026-12-18T16:59:00Z");

        Instant baseWithoutExt = AssignmentScoringPolicy.computeBaseDueAt(dueAt, null);
        Instant baseWithExt = AssignmentScoringPolicy.computeBaseDueAt(dueAt, extendedDueAt);

        assertThat(baseWithoutExt).isEqualTo(dueAt);
        assertThat(baseWithExt).isEqualTo(extendedDueAt);
        assertThat(AssignmentScoringPolicy.computeFinalCutoffAt(baseWithExt, LatePolicy.REJECT, 3))
                .isEqualTo(extendedDueAt);
        assertThat(AssignmentScoringPolicy.computeFinalCutoffAt(baseWithExt, LatePolicy.ALLOW_LATE, 2))
                .isEqualTo(Instant.parse("2026-12-20T16:59:00Z"));

        // Khi giảng viên dời dueAt chung muộn hơn extended_due_at đã cấp -> hạn cơ sở lấy max(extended_due_at, due_at)
        Instant postponedDueAt = Instant.parse("2026-12-22T16:59:00Z");
        assertThat(AssignmentScoringPolicy.computeBaseDueAt(postponedDueAt, extendedDueAt))
                .isEqualTo(postponedDueAt);
    }
}
