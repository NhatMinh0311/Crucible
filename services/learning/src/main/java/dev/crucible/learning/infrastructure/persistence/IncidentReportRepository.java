package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.IncidentReportEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface IncidentReportRepository extends JpaRepository<IncidentReportEntity, UUID> {

    List<IncidentReportEntity> findByExamIdOrderByCreatedAtDesc(UUID examId);

    List<IncidentReportEntity> findByExamIdIn(Collection<UUID> examIds);
}
