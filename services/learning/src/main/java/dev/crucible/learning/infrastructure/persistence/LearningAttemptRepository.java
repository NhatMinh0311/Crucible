package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LearningAttemptEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface LearningAttemptRepository extends JpaRepository<LearningAttemptEntity, UUID> {

    List<LearningAttemptEntity> findByContextTypeAndContextIdAndUserId(AttemptContextType contextType,
                                                                       UUID contextId,
                                                                       UUID userId);

    List<LearningAttemptEntity> findByContextTypeAndContextIdIn(AttemptContextType contextType,
                                                                Collection<UUID> contextIds);

    int countByContextTypeAndContextIdAndUserId(AttemptContextType contextType,
                                                UUID contextId,
                                                UUID userId);

    @Query("SELECT COALESCE(MAX(a.attemptNumber), 0) FROM LearningAttemptEntity a WHERE a.contextType = :contextType AND a.contextId = :contextId AND a.userId = :userId")
    int findMaxAttemptNumber(@Param("contextType") AttemptContextType contextType,
                             @Param("contextId") UUID contextId,
                             @Param("userId") UUID userId);
}
