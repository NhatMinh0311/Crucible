package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.CheatingSignalEntity;
import dev.crucible.learning.domain.CheatingSignalType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CheatingSignalRepository extends JpaRepository<CheatingSignalEntity, UUID> {

    List<CheatingSignalEntity> findByExamIdOrderByDetectedAtDesc(UUID examId);

    boolean existsByExamIdAndUserIdAndSignalType(UUID examId, UUID userId, CheatingSignalType signalType);
}
