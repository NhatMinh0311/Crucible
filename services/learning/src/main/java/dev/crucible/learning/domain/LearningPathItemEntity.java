package dev.crucible.learning.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "learning_path_items")
public class LearningPathItemEntity {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "path_id", nullable = false)
    private LearningPathEntity path;

    @Column(name = "lab_id", nullable = false)
    private UUID labId;

    @Column(name = "item_order", nullable = false)
    private int itemOrder;

    @Column(name = "min_score", nullable = false, precision = 10, scale = 2)
    private BigDecimal minScore = BigDecimal.ZERO;

    @Column(name = "prerequisite_item_id")
    private UUID prerequisiteItemId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public LearningPathItemEntity() {
    }

    public LearningPathItemEntity(LearningPathEntity path,
                                  UUID labId,
                                  int itemOrder,
                                  BigDecimal minScore,
                                  UUID prerequisiteItemId) {
        this.id = UUID.randomUUID();
        this.path = path;
        this.labId = labId;
        this.itemOrder = itemOrder;
        this.minScore = minScore != null ? minScore : BigDecimal.ZERO;
        this.prerequisiteItemId = prerequisiteItemId;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public LearningPathEntity getPath() {
        return path;
    }

    public void setPath(LearningPathEntity path) {
        this.path = path;
    }

    public UUID getLabId() {
        return labId;
    }

    public void setLabId(UUID labId) {
        this.labId = labId;
    }

    public int getItemOrder() {
        return itemOrder;
    }

    public void setItemOrder(int itemOrder) {
        this.itemOrder = itemOrder;
    }

    public BigDecimal getMinScore() {
        return minScore;
    }

    public void setMinScore(BigDecimal minScore) {
        this.minScore = minScore;
    }

    public UUID getPrerequisiteItemId() {
        return prerequisiteItemId;
    }

    public void setPrerequisiteItemId(UUID prerequisiteItemId) {
        this.prerequisiteItemId = prerequisiteItemId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
