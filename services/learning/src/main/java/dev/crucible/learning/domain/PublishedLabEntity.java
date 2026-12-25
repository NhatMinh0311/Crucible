package dev.crucible.learning.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "published_labs")
public class PublishedLabEntity {

    @Id
    @Column(name = "version_id", nullable = false)
    private UUID versionId;

    @Column(name = "lab_id", nullable = false)
    private UUID labId;

    @Column(nullable = false)
    private int version;

    @Column(nullable = false, length = 128)
    private String slug;

    @Column(nullable = false)
    private String title;

    @Column(name = "max_score", nullable = false, precision = 10, scale = 2)
    private BigDecimal maxScore = BigDecimal.valueOf(100);

    @Column(name = "step_count", nullable = false)
    private int stepCount = 1;

    @Column(nullable = false)
    private String image;

    @Column(nullable = false, length = 32)
    private String profile = "small";

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt = Instant.now();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<String> capabilities = new ArrayList<>();

    public PublishedLabEntity() {
    }

    public PublishedLabEntity(UUID versionId,
                              UUID labId,
                              int version,
                              String slug,
                              String title,
                              BigDecimal maxScore,
                              int stepCount,
                              String image,
                              String profile,
                              Instant publishedAt) {
        this.versionId = versionId;
        this.labId = labId;
        this.version = version;
        this.slug = slug;
        this.title = title;
        this.maxScore = maxScore != null ? maxScore : BigDecimal.valueOf(100);
        this.stepCount = stepCount;
        this.image = image != null ? image : "ubuntu-nginx";
        this.profile = profile != null ? profile : "small";
        this.publishedAt = publishedAt != null ? publishedAt : Instant.now();
    }

    public UUID getVersionId() {
        return versionId;
    }

    public void setVersionId(UUID versionId) {
        this.versionId = versionId;
    }

    public UUID getLabId() {
        return labId;
    }

    public void setLabId(UUID labId) {
        this.labId = labId;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public BigDecimal getMaxScore() {
        return maxScore;
    }

    public void setMaxScore(BigDecimal maxScore) {
        this.maxScore = maxScore;
    }

    public int getStepCount() {
        return stepCount;
    }

    public void setStepCount(int stepCount) {
        this.stepCount = stepCount;
    }

    public String getImage() {
        return image;
    }

    public void setImage(String image) {
        this.image = image;
    }

    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = profile;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities != null ? new ArrayList<>(capabilities) : new ArrayList<>();
    }
}
