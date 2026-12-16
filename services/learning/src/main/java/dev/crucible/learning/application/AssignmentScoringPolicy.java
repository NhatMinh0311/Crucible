package dev.crucible.learning.application;

import dev.crucible.learning.domain.LatePolicy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;

/**
 * Quy tắc thuần tính hạn nộp cuối cùng, số ngày nộp muộn và điểm sau phạt nộp muộn (BR-M3.02, BR-M3.04, AC-L1.4).
 */
public final class AssignmentScoringPolicy {

    private static final long NANOS_PER_DAY = Duration.ofHours(24).toNanos();

    private AssignmentScoringPolicy() {
    }

    /**
     * Hạn nộp cơ sở: {@code max(extended_due_at, due_at)} khi có gia hạn riêng, ngược lại là {@code due_at} (BR-M3.02).
     * Đảm bảo khi giảng viên dời hạn nộp chung muộn hơn, sinh viên đã được gia hạn không có hạn sớm hơn cả lớp.
     */
    public static Instant computeBaseDueAt(Instant assignmentDueAt, Instant extendedDueAt) {
        if (extendedDueAt == null) {
            return assignmentDueAt;
        }
        if (assignmentDueAt == null) {
            return extendedDueAt;
        }
        return extendedDueAt.isAfter(assignmentDueAt) ? extendedDueAt : assignmentDueAt;
    }

    /** Hạn cuối cùng được phép tạo lượt và là mốc nộp tự động của bài tập. */
    public static Instant computeFinalCutoffAt(Instant baseDueAt, LatePolicy latePolicy, int maxLateDays) {
        if (latePolicy == LatePolicy.ALLOW_LATE && maxLateDays > 0) {
            return baseDueAt.plus(Duration.ofDays(maxLateDays));
        }
        return baseDueAt;
    }

    /**
     * Số ngày muộn: {@code ceil((submitted_at - hạn_cơ_sở) / 24h)}; bằng {@code 0} nếu nộp đúng hạn.
     */
    public static int calculateLateDays(Instant submittedAt, Instant baseDueAt) {
        if (submittedAt == null || baseDueAt == null || !submittedAt.isAfter(baseDueAt)) {
            return 0;
        }
        Duration overdue = Duration.between(baseDueAt, submittedAt);
        long wholeDays = overdue.toDays();
        Duration remainder = overdue.minusDays(wholeDays);
        long ceilDays = remainder.isZero() ? wholeDays : wholeDays + 1;
        return Math.toIntExact(ceilDays);
    }

    /**
     * Điểm cuối của lượt làm bài tập: {@code max(0, round(score * (1 - late_days * late_penalty_per_day), 2))}.
     */
    public static BigDecimal calculateFinalScore(BigDecimal rawScore, int lateDays, BigDecimal latePenaltyPerDay) {
        if (rawScore == null || rawScore.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (lateDays <= 0 || latePenaltyPerDay == null || latePenaltyPerDay.compareTo(BigDecimal.ZERO) <= 0) {
            return rawScore.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal totalPenalty = latePenaltyPerDay.multiply(BigDecimal.valueOf(lateDays));
        BigDecimal factor = BigDecimal.ONE.subtract(totalPenalty);
        if (factor.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return rawScore.multiply(factor).setScale(2, RoundingMode.HALF_UP);
    }
}
