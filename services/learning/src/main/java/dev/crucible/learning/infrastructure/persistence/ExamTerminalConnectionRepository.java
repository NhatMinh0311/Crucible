package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.ExamTerminalConnectionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ExamTerminalConnectionRepository extends JpaRepository<ExamTerminalConnectionEntity, Long> {

    List<ExamTerminalConnectionEntity> findByAttemptIdOrderByConnectedAtDesc(UUID attemptId);
}
