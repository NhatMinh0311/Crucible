package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.RegradeRequestEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RegradeRequestRepository extends JpaRepository<RegradeRequestEntity, UUID> {

    List<RegradeRequestEntity> findByExamIdOrderByCreatedAtDesc(UUID examId);

    Optional<RegradeRequestEntity> findByExamIdAndUserId(UUID examId, UUID userId);

    boolean existsByExamIdAndUserId(UUID examId, UUID userId);
}
