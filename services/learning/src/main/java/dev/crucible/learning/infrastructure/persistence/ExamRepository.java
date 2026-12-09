package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.ExamEntity;
import dev.crucible.learning.domain.ExamStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExamRepository extends JpaRepository<ExamEntity, UUID> {

    List<ExamEntity> findByClassIdOrderByStartTimeDesc(UUID classId);

    List<ExamEntity> findByClassIdAndStatusInAndEndTimeAfter(
            UUID classId, Collection<ExamStatus> statuses, Instant after
    );

    List<ExamEntity> findByStatusIn(Collection<ExamStatus> statuses);

    List<ExamEntity> findByStatusAndEndTimeLessThanEqual(ExamStatus status, Instant now);

    List<ExamEntity> findByStatusAndStartTimeBetween(ExamStatus status, Instant from, Instant to);
}
