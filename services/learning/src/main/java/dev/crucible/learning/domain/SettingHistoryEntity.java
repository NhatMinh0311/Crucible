package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Lịch sử thay đổi tham số hệ thống của M3 (CR-MOD-M3 mục 3.1, AC-P1.3, BR-M3.23).
 */
@Entity
@Table(name = "settings_history")
public class SettingHistoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String key;

    @Column(name = "old_value", nullable = false, precision = 12, scale = 4)
    private BigDecimal oldValue;

    @Column(name = "new_value", nullable = false, precision = 12, scale = 4)
    private BigDecimal newValue;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt = Instant.now();

    @Column(name = "changed_by", nullable = false)
    private UUID changedBy;

    public SettingHistoryEntity() {
    }

    public SettingHistoryEntity(String key, BigDecimal oldValue, BigDecimal newValue, Instant changedAt, UUID changedBy) {
        this.key = key;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.changedAt = changedAt;
        this.changedBy = changedBy;
    }

    public Long getId() {
        return id;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public BigDecimal getOldValue() {
        return oldValue;
    }

    public void setOldValue(BigDecimal oldValue) {
        this.oldValue = oldValue;
    }

    public BigDecimal getNewValue() {
        return newValue;
    }

    public void setNewValue(BigDecimal newValue) {
        this.newValue = newValue;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public void setChangedAt(Instant changedAt) {
        this.changedAt = changedAt;
    }

    public UUID getChangedBy() {
        return changedBy;
    }

    public void setChangedBy(UUID changedBy) {
        this.changedBy = changedBy;
    }
}
