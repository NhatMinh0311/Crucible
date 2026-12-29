package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.ExamTerminalCommandEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ExamTerminalCommandRepository extends JpaRepository<ExamTerminalCommandEntity, Long> {

    List<ExamTerminalCommandEntity> findByExamIdOrderByIdAsc(UUID examId);
}
