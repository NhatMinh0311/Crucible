package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.AssignmentExtensionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssignmentExtensionRepository extends JpaRepository<AssignmentExtensionEntity, UUID> {

    Optional<AssignmentExtensionEntity> findByAssignmentIdAndUserId(UUID assignmentId, UUID userId);

    List<AssignmentExtensionEntity> findByAssignmentIdIn(Collection<UUID> assignmentIds);

    List<AssignmentExtensionEntity> findByAssignmentIdOrderByCreatedAtDesc(UUID assignmentId);
}
