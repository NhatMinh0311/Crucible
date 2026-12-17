package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.EmailOutboxEntity;
import dev.crucible.learning.domain.EmailOutboxStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EmailOutboxRepository extends JpaRepository<EmailOutboxEntity, UUID> {

    List<EmailOutboxEntity> findByStatusOrderByCreatedAtAsc(EmailOutboxStatus status, Pageable pageable);
}
