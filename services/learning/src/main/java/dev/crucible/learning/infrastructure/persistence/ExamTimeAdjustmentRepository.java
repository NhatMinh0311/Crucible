package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.ExamTimeAdjustmentEntity;
import dev.crucible.learning.domain.ExamTimeAdjustmentStatus;
import dev.crucible.learning.domain.ExamTimeAdjustmentType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExamTimeAdjustmentRepository extends JpaRepository<ExamTimeAdjustmentEntity, UUID> {

    List<ExamTimeAdjustmentEntity> findByExamIdOrderByCreatedAtDesc(UUID examId);

    List<ExamTimeAdjustmentEntity> findByExamIdAndUserIdOrderByCreatedAtDesc(UUID examId, UUID userId);

    long countByExamIdAndStatus(UUID examId, ExamTimeAdjustmentStatus status);

    @Query("""
            SELECT COALESCE(SUM(a.minutes), 0)
            FROM ExamTimeAdjustmentEntity a
            WHERE a.examId = :examId
              AND a.userId = :userId
              AND a.adjustmentType = :type
              AND a.status = :status
            """)
    int sumMinutesByExamAndUserAndTypeAndStatus(@Param("examId") UUID examId,
                                                @Param("userId") UUID userId,
                                                @Param("type") ExamTimeAdjustmentType type,
                                                @Param("status") ExamTimeAdjustmentStatus status);

    @Modifying
    @Query("""
            UPDATE ExamTimeAdjustmentEntity a
            SET a.status = dev.crucible.learning.domain.ExamTimeAdjustmentStatus.EXPIRED,
                a.decidedAt = :decidedAt
            WHERE a.examId = :examId
              AND a.userId = :userId
              AND a.status = dev.crucible.learning.domain.ExamTimeAdjustmentStatus.PENDING
            """)
    int expirePendingByExamIdAndUserId(@Param("examId") UUID examId,
                                       @Param("userId") UUID userId,
                                       @Param("decidedAt") Instant decidedAt);

    List<ExamTimeAdjustmentEntity> findByExamIdInAndStatus(
            Collection<UUID> examIds, ExamTimeAdjustmentStatus status
    );
}
