package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.PublishedLabEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PublishedLabRepository extends JpaRepository<PublishedLabEntity, UUID> {

    Optional<PublishedLabEntity> findFirstByLabIdOrderByVersionDesc(UUID labId);

    List<PublishedLabEntity> findByLabIdInOrderByVersionDesc(Collection<UUID> labIds);

    List<PublishedLabEntity> findAllByOrderByTitleAscVersionDesc();
}
