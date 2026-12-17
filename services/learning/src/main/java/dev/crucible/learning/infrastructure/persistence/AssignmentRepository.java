package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.AssignmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AssignmentRepository extends JpaRepository<AssignmentEntity, UUID> {

    List<AssignmentEntity> findByClassIdOrderByDueAtAscCreatedAtAsc(UUID classId);

    /**
     * Tìm các bài tập có khung giờ cao điểm [dueAt - window, dueAt] chồng lấn với [windowFrom, windowTo],
     * tương đương dueAt trong (windowFrom, windowTo + window).
     */
    @Query("SELECT a FROM AssignmentEntity a WHERE a.dueAt > :minDueAt AND a.dueAt < :maxDueAt")
    List<AssignmentEntity> findWithOverlappingPeakWindow(@Param("minDueAt") Instant minDueAt,
                                                         @Param("maxDueAt") Instant maxDueAt);

    List<AssignmentEntity> findByDueAtBetween(Instant from, Instant to);
}
