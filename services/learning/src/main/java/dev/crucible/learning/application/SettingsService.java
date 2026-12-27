package dev.crucible.learning.application;

import dev.crucible.learning.api.ProblemException;
import dev.crucible.learning.api.generated.model.Setting;
import dev.crucible.learning.api.generated.model.SettingChange;
import dev.crucible.learning.api.generated.model.SettingChangeListResponse;
import dev.crucible.learning.api.generated.model.SettingListResponse;
import dev.crucible.learning.api.generated.model.SettingUpdate;
import dev.crucible.learning.domain.SettingDefinition;
import dev.crucible.learning.domain.SettingEntity;
import dev.crucible.learning.domain.SettingHistoryEntity;
import dev.crucible.learning.infrastructure.persistence.SettingHistoryRepository;
import dev.crucible.learning.infrastructure.persistence.SettingRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Nghiệp vụ quản trị 5 tham số hệ thống của module M3 (P04, AC-P1.1–AC-P1.4, BR-M3.23, CR-DOC-03 mục 3.6).
 */
@Service
public class SettingsService {

    private static final String ADMIN_REQUIRED_MESSAGE = "Chỉ quản trị viên (ADMIN) mới có quyền quản lý tham số hệ thống";
    private static final String SETTING_NOT_FOUND_MESSAGE = "Không tìm thấy tham số hệ thống";

    private final SettingRepository settingRepository;
    private final SettingHistoryRepository settingHistoryRepository;

    public SettingsService(SettingRepository settingRepository,
                           SettingHistoryRepository settingHistoryRepository) {
        this.settingRepository = settingRepository;
        this.settingHistoryRepository = settingHistoryRepository;
    }

    @Transactional(readOnly = true)
    public SettingListResponse listSettings(boolean isAdmin) {
        requireAdmin(isAdmin);
        Map<String, SettingEntity> stored = settingRepository.findAll().stream()
                .collect(Collectors.toMap(SettingEntity::getKey, Function.identity(), (a, b) -> a));

        List<Setting> items = new ArrayList<>();
        for (SettingDefinition def : SettingDefinition.all()) {
            SettingEntity entity = stored.get(def.key());
            items.add(toSettingDto(def, entity));
        }
        return new SettingListResponse(items);
    }

    @Transactional
    public Setting updateSetting(String key, SettingUpdate update, UUID adminUserId, boolean isAdmin) {
        requireAdmin(isAdmin);
        SettingDefinition def = SettingDefinition.findByKey(key)
                .orElseThrow(() -> ProblemException.notFound(SETTING_NOT_FOUND_MESSAGE));

        if (update == null || update.getValue() == null) {
            throw ProblemException.validationFailed("Thiếu giá trị tham số (value)");
        }
        BigDecimal requested = update.getValue();
        validateRangeAndPrecision(def, requested);
        BigDecimal normalizedNew = normalizeNumber(requested);

        SettingEntity entity = settingRepository.findById(def.key())
                .orElseGet(() -> new SettingEntity(def.key(), def.defaultValue()));

        BigDecimal currentValue = entity.getValue() != null ? entity.getValue() : def.defaultValue();
        if (currentValue.compareTo(normalizedNew) == 0) {
            // CR-DOC-03 mục 3.6: giá trị bằng giá trị hiện hành không ghi lịch sử
            return toSettingDto(def, entity);
        }

        Instant now = Instant.now();
        entity.setValue(normalizedNew);
        entity.setUpdatedAt(now);
        entity.setUpdatedBy(adminUserId);
        SettingEntity saved = settingRepository.save(entity);

        SettingHistoryEntity history = new SettingHistoryEntity(
                def.key(),
                normalizeNumber(currentValue),
                normalizedNew,
                now,
                adminUserId
        );
        settingHistoryRepository.save(history);

        return toSettingDto(def, saved);
    }

    @Transactional(readOnly = true)
    public SettingChangeListResponse listSettingChanges(String key, int page, int size, boolean isAdmin) {
        requireAdmin(isAdmin);
        SettingDefinition def = SettingDefinition.findByKey(key)
                .orElseThrow(() -> ProblemException.notFound(SETTING_NOT_FOUND_MESSAGE));

        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));

        List<SettingHistoryEntity> rows = settingHistoryRepository
                .findByKeyOrderByChangedAtDescIdDesc(def.key(), PageRequest.of(safePage, safeSize));

        List<SettingChange> items = rows.stream()
                .map(row -> new SettingChange(
                        SettingChange.KeyEnum.fromValue(row.getKey()),
                        normalizeNumber(row.getOldValue()),
                        normalizeNumber(row.getNewValue()),
                        row.getChangedAt().atOffset(ZoneOffset.UTC),
                        row.getChangedBy()
                ))
                .toList();

        return new SettingChangeListResponse(items);
    }

    private void requireAdmin(boolean isAdmin) {
        if (!isAdmin) {
            throw ProblemException.forbidden(ADMIN_REQUIRED_MESSAGE);
        }
    }

    private void validateRangeAndPrecision(SettingDefinition def, BigDecimal value) {
        if (def.requiresInteger() && value.stripTrailingZeros().scale() > 0) {
            throw ProblemException.unprocessable(
                    "SETTING_OUT_OF_RANGE",
                    "Tham số " + def.key() + " yêu cầu giá trị số nguyên trong khoảng ["
                            + normalizeNumber(def.minimum()) + ", " + normalizeNumber(def.maximum()) + "]"
            );
        }
        if (value.compareTo(def.minimum()) < 0 || value.compareTo(def.maximum()) > 0) {
            throw ProblemException.unprocessable(
                    "SETTING_OUT_OF_RANGE",
                    "Giá trị của tham số " + def.key() + " phải nằm trong khoảng ["
                            + normalizeNumber(def.minimum()) + ", " + normalizeNumber(def.maximum()) + "]"
            );
        }
    }

    private Setting toSettingDto(SettingDefinition def, SettingEntity entity) {
        BigDecimal current = entity != null && entity.getValue() != null
                ? normalizeNumber(entity.getValue())
                : normalizeNumber(def.defaultValue());

        Setting dto = new Setting(
                Setting.KeyEnum.fromValue(def.key()),
                current,
                normalizeNumber(def.defaultValue()),
                normalizeNumber(def.minimum()),
                normalizeNumber(def.maximum()),
                def.unit(),
                def.description()
        );
        // CR-DOC-03 mục 3.6: updatedAt và updatedBy chỉ có khi tham số từng được sửa
        if (entity != null && entity.getUpdatedBy() != null) {
            if (entity.getUpdatedAt() != null) {
                dto.setUpdatedAt(entity.getUpdatedAt().atOffset(ZoneOffset.UTC));
            }
            dto.setUpdatedBy(entity.getUpdatedBy());
        }
        return dto;
    }

    private static BigDecimal normalizeNumber(BigDecimal val) {
        if (val == null) {
            return null;
        }
        BigDecimal stripped = val.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
