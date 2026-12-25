package dev.crucible.learning.application;

import java.time.Duration;
import java.time.Instant;

/**
 * Quy tắc tính toán thuần cho kỳ thi: thời lượng, phòng chờ, sessionUntil và bù giờ tự động có trần
 * (BR-M3.07, BR-M3.08, BR-M3.10, BR-M3.17, BR-M3.25).
 */
public final class ExamPolicy {

    private ExamPolicy() {
    }

    public static long computeDurationMinutes(Instant startTime, Instant endTime) {
        if (startTime == null || endTime == null || !endTime.isAfter(startTime)) {
            return 0;
        }
        long seconds = Duration.between(startTime, endTime).getSeconds();
        return (seconds + 59) / 60;
    }

    public static Instant computeWaitingRoomOpensAt(Instant startTime, int waitingRoomMinutes) {
        return startTime.minus(Duration.ofMinutes(Math.max(0, waitingRoomMinutes)));
    }

    public static Instant computeSessionUntil(Instant endTime,
                                              int autoCompensationMaxMinutes,
                                              int extraTimeMaxMinutes) {
        int bufferMinutes = Math.max(0, autoCompensationMaxMinutes) + Math.max(0, extraTimeMaxMinutes);
        return endTime.plus(Duration.ofMinutes(bufferMinutes));
    }

    /**
     * Tính số giây bù tự động được cấp thêm cho một lần gián đoạn, bảo đảm tổng đã bù không vượt
     * {@code maxCompensationMinutes * 60} (BR-M3.10, AC-L2.4).
     */
    public static int computeAutoCompensationSeconds(Instant lostAt,
                                                     Instant resumedAt,
                                                     int alreadyCompensatedSeconds,
                                                     int maxCompensationMinutes) {
        if (lostAt == null || resumedAt == null || !resumedAt.isAfter(lostAt)) {
            return 0;
        }
        int capSeconds = Math.max(0, maxCompensationMinutes) * 60;
        int remainingCap = Math.max(0, capSeconds - Math.max(0, alreadyCompensatedSeconds));
        if (remainingCap == 0) {
            return 0;
        }
        long elapsedSeconds = Duration.between(lostAt, resumedAt).getSeconds();
        if (elapsedSeconds <= 0) {
            return 0;
        }
        return (int) Math.min(elapsedSeconds, remainingCap);
    }

    public static int secondsToRoundedUpMinutes(int seconds) {
        if (seconds <= 0) {
            return 0;
        }
        return (seconds + 59) / 60;
    }
}
