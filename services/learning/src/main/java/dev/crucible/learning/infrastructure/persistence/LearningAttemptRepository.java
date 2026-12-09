package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.AttemptContextType;
import dev.crucible.learning.domain.LearningAttemptEntity;
import dev.crucible.learning.domain.LearningAttemptState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LearningAttemptRepository extends JpaRepository<LearningAttemptEntity, UUID> {

    Optional<LearningAttemptEntity> findByUserIdAndIdempotencyKey(UUID userId, UUID idempotencyKey);

    List<LearningAttemptEntity> findByContextTypeAndContextIdAndUserId(AttemptContextType contextType,
                                                                       UUID contextId,
                                                                       UUID userId);

    List<LearningAttemptEntity> findByContextTypeAndContextIdAndUserIdAndStateIn(AttemptContextType contextType,
                                                                                 UUID contextId,
                                                                                 UUID userId,
                                                                                 Collection<LearningAttemptState> states);

    List<LearningAttemptEntity> findByContextTypeAndContextIdIn(AttemptContextType contextType,
                                                                Collection<UUID> contextIds);

    int countByContextTypeAndContextIdAndUserId(AttemptContextType contextType,
                                                UUID contextId,
                                                UUID userId);

    @Query("SELECT COALESCE(MAX(a.attemptNumber), 0) FROM LearningAttemptEntity a WHERE a.contextType = :contextType AND a.contextId = :contextId AND a.userId = :userId")
    int findMaxAttemptNumber(@Param("contextType") AttemptContextType contextType,
                             @Param("contextId") UUID contextId,
                             @Param("userId") UUID userId);

    @Query("""
            SELECT a FROM LearningAttemptEntity a
            WHERE a.contextType = :contextType
              AND a.state IN :states
              AND a.effectiveDeadline IS NOT NULL
              AND a.effectiveDeadline <= :now
            ORDER BY a.effectiveDeadline ASC
            """)
    List<LearningAttemptEntity> findOverdueAttempts(@Param("contextType") AttemptContextType contextType,
                                                    @Param("states") Collection<LearningAttemptState> states,
                                                    @Param("now") Instant now);

    Optional<LearningAttemptEntity> findBySessionId(UUID sessionId);

    Optional<LearningAttemptEntity> findFirstByContextTypeAndContextIdAndUserIdOrderByAttemptNumberDesc(
            AttemptContextType contextType, UUID contextId, UUID userId
    );

    boolean existsByContextTypeAndContextIdAndStateIn(
            AttemptContextType contextType, UUID contextId, Collection<LearningAttemptState> states
    );
}
