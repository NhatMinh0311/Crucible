package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.LearningPathItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LearningPathItemRepository extends JpaRepository<LearningPathItemEntity, UUID> {

    List<LearningPathItemEntity> findByPathIdOrderByItemOrderAsc(UUID pathId);
}
