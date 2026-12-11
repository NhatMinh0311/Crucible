package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.LearningPathEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface LearningPathRepository extends JpaRepository<LearningPathEntity, UUID> {

    Optional<LearningPathEntity> findByClassId(UUID classId);
}
