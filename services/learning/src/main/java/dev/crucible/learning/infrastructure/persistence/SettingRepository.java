package dev.crucible.learning.infrastructure.persistence;

import dev.crucible.learning.domain.SettingEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SettingRepository extends JpaRepository<SettingEntity, String> {
}
