package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.ClassMemberEntity;
import dev.crucible.learning.domain.ClassRole;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClassMemberRepository extends JpaRepository<ClassMemberEntity, UUID> {

    List<ClassMemberEntity> findByClazzId(UUID classId);

    List<ClassMemberEntity> findByClazzIdAndRole(UUID classId, ClassRole role);

    long countByClazzIdAndRole(UUID classId, ClassRole role);

    @Query("SELECT m.userId FROM ClassMemberEntity m WHERE m.clazz.id = :classId AND m.role = :role AND m.userId IS NOT NULL")
    List<UUID> findUserIdsByClazzIdAndRole(@Param("classId") UUID classId, @Param("role") ClassRole role);

    Optional<ClassMemberEntity> findByClazzIdAndUserId(UUID classId, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM ClassMemberEntity m WHERE m.clazz.id = :classId AND m.userId = :userId")
    Optional<ClassMemberEntity> findByClazzIdAndUserIdForUpdate(@Param("classId") UUID classId, @Param("userId") UUID userId);

    Optional<ClassMemberEntity> findByIdAndClazzId(UUID id, UUID classId);

    long countByClazzId(UUID classId);

    @Query("SELECT m.clazz.id, COUNT(m) FROM ClassMemberEntity m WHERE m.clazz.id IN :classIds GROUP BY m.clazz.id")
    List<Object[]> countByClazzIds(@Param("classIds") Collection<UUID> classIds);

    @Query("SELECT m.clazz.id, m.role FROM ClassMemberEntity m WHERE m.clazz.id IN :classIds AND m.userId = :userId")
    List<Object[]> findRolesByClazzIdsAndUserId(@Param("classIds") Collection<UUID> classIds, @Param("userId") UUID userId);

    @Query("SELECT CASE WHEN COUNT(m) > 0 THEN true ELSE false END FROM ClassMemberEntity m WHERE m.clazz.id = :classId AND LOWER(m.email) = LOWER(:email)")
    boolean existsByClazzIdAndEmail(@Param("classId") UUID classId, @Param("email") String email);

    boolean existsByClazzIdAndStudentIdNumber(UUID classId, String studentIdNumber);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ClassMemberEntity m
            SET m.userId = :userId, m.locale = :locale, m.joinedAt = :joinedAt
            WHERE LOWER(m.email) = LOWER(:email)
              AND m.userId IS NULL
              AND NOT EXISTS (
                  SELECT 1 FROM ClassMemberEntity m2
                  WHERE m2.clazz.id = m.clazz.id AND m2.userId = :userId
              )
            """)
    int linkUserIdByEmail(@Param("email") String email,
                          @Param("userId") UUID userId,
                          @Param("locale") String locale,
                          @Param("joinedAt") Instant joinedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ClassMemberEntity m SET m.locale = :locale WHERE m.userId = :userId AND m.locale <> :locale")
    int updateLocaleByUserId(@Param("userId") UUID userId, @Param("locale") String locale);
}
