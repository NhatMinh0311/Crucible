package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.SettingHistoryEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SettingHistoryRepository extends JpaRepository<SettingHistoryEntity, Long> {

    List<SettingHistoryEntity> findByKeyOrderByChangedAtDescIdDesc(String key, Pageable pageable);
}
