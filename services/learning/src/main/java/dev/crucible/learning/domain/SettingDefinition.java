package dev.crucible.learning.domain;

import dev.crucible.learning.api.generated.model.Setting;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Định nghĩa siêu dữ liệu cho 5 tham số hệ thống thuộc sở hữu module M3
 * (CR-DOC-01 mục 5.6, CR-MOD-M3 mục 11.2, BR-M3.23).
 */
public record SettingDefinition(
        String key,
        BigDecimal defaultValue,
        BigDecimal minimum,
        BigDecimal maximum,
        Setting.UnitEnum unit,
        String description
) {
    private static final List<SettingDefinition> ALL = List.of(
            new SettingDefinition(
                    "exam.maxDurationMinutes",
                    BigDecimal.valueOf(180),
                    BigDecimal.valueOf(30),
                    BigDecimal.valueOf(300),
                    Setting.UnitEnum.MINUTES,
                    "Thời lượng tối đa của kỳ thi (phút); chốt vào kỳ thi khi lên lịch"
            ),
            new SettingDefinition(
                    "exam.autoCompensationMaxMinutes",
                    BigDecimal.valueOf(15),
                    BigDecimal.valueOf(0),
                    BigDecimal.valueOf(60),
                    Setting.UnitEnum.MINUTES,
                    "Trần bù giờ tự động mỗi sinh viên mỗi kỳ thi (phút); chốt vào kỳ thi khi lên lịch"
            ),
            new SettingDefinition(
                    "exam.extraTimeMaxMinutes",
                    BigDecimal.valueOf(30),
                    BigDecimal.valueOf(0),
                    BigDecimal.valueOf(120),
                    Setting.UnitEnum.MINUTES,
                    "Trần cộng giờ của giảng viên mỗi sinh viên mỗi kỳ thi (phút); chốt vào kỳ thi khi lên lịch"
            ),
            new SettingDefinition(
                    "exam.waitingRoomMinutes",
                    BigDecimal.valueOf(15),
                    BigDecimal.valueOf(5),
                    BigDecimal.valueOf(60),
                    Setting.UnitEnum.MINUTES,
                    "Thời gian mở phòng chờ trước giờ thi (phút); chốt vào kỳ thi khi lên lịch"
            ),
            new SettingDefinition(
                    "regrade.defaultWindowDays",
                    BigDecimal.valueOf(7),
                    BigDecimal.valueOf(1),
                    BigDecimal.valueOf(30),
                    Setting.UnitEnum.DAYS,
                    "Thời hạn phúc khảo mặc định sau khi công bố điểm kỳ thi (ngày)"
            )
    );

    private static final Map<String, SettingDefinition> BY_KEY;

    static {
        Map<String, SettingDefinition> map = new LinkedHashMap<>();
        for (SettingDefinition def : ALL) {
            map.put(def.key(), def);
        }
        BY_KEY = Collections.unmodifiableMap(map);
    }

    public static List<SettingDefinition> all() {
        return ALL;
    }

    public static Optional<SettingDefinition> findByKey(String key) {
        if (key == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_KEY.get(key));
    }

    public boolean requiresInteger() {
        return unit != Setting.UnitEnum.RATIO;
    }
}
