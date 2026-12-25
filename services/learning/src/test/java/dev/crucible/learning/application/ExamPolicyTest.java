package dev.crucible.learning.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kiểm thử đơn vị các quy tắc tính toán thuần cho kỳ thi (BR-M3.07, BR-M3.08, BR-M3.10, AC-L2.4).
 */
class ExamPolicyTest {

    @Test
    @DisplayName("AC_L2_2 BR_M3_08: sessionUntil bằng end_time + auto_compensation_max_minutes + extra_time_max_minutes")
    void computeSessionUntil_addsBothCaps_AC_L2_2_BR_M3_08() {
        Instant end = Instant.parse("2026-12-20T04:00:00Z");
        Instant sessionUntil = ExamPolicy.computeSessionUntil(end, 15, 30);
        assertThat(sessionUntil).isEqualTo(Instant.parse("2026-12-20T04:45:00Z"));
    }

    @Test
    @DisplayName("AC_L2_4 BR_M3_10: Bù giờ tự động theo event.time - lost_at và bị chặn tại trần auto_compensation_max_minutes")
    void computeAutoCompensationSeconds_capsAtMaxMinutes_AC_L2_4_BR_M3_10() {
        Instant lostAt = Instant.parse("2026-12-20T02:30:00Z");
        // Mất 4 phút (240s), chưa bù trước đó, trần 15 phút (900s) -> bù đủ 240s
        assertThat(ExamPolicy.computeAutoCompensationSeconds(
                lostAt, lostAt.plus(4, ChronoUnit.MINUTES), 0, 15
        )).isEqualTo(240);

        // Lần gián đoạn tiếp theo kéo dài 20 phút (1200s), đã bù 240s -> chỉ được bù thêm 660s (= 900 - 240)
        assertThat(ExamPolicy.computeAutoCompensationSeconds(
                lostAt, lostAt.plus(20, ChronoUnit.MINUTES), 240, 15
        )).isEqualTo(660);

        // Đã chạm trần 900s -> bù 0s
        assertThat(ExamPolicy.computeAutoCompensationSeconds(
                lostAt, lostAt.plus(5, ChronoUnit.MINUTES), 900, 15
        )).isZero();
    }

    @Test
    @DisplayName("BR_M3_07 BR_M3_25: Thời lượng kỳ thi và thời điểm mở phòng chờ tính chính xác")
    void computeDurationAndWaitingRoom_BR_M3_07_BR_M3_25() {
        Instant start = Instant.parse("2026-12-20T02:00:00Z");
        Instant end = Instant.parse("2026-12-20T03:30:00Z");
        assertThat(ExamPolicy.computeDurationMinutes(start, end)).isEqualTo(90);
        assertThat(ExamPolicy.computeWaitingRoomOpensAt(start, 15))
                .isEqualTo(Instant.parse("2026-12-20T01:45:00Z"));
    }
}
