package dev.crucible.learning.api;

import dev.crucible.learning.api.generated.SettingsApi;
import dev.crucible.learning.api.generated.model.Setting;
import dev.crucible.learning.api.generated.model.SettingChangeListResponse;
import dev.crucible.learning.api.generated.model.SettingListResponse;
import dev.crucible.learning.api.generated.model.SettingUpdate;
import dev.crucible.learning.application.SettingsService;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Controller REST quản trị tham số hệ thống của module M3 (P04, AC-P1.1–AC-P1.4, BR-M3.23, SCR-42).
 */
@RestController
public class SettingsController implements SettingsApi {

    private final SettingsService settingsService;
    private final UserContext userContext;

    public SettingsController(SettingsService settingsService, UserContext userContext) {
        this.settingsService = settingsService;
        this.userContext = userContext;
    }

    @Override
    public ResponseEntity<SettingListResponse> listSettings() {
        userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(settingsService.listSettings(isAdmin));
    }

    @Override
    public ResponseEntity<Setting> updateSetting(String key, SettingUpdate settingUpdate) {
        UUID userId = userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        return ResponseEntity.ok(settingsService.updateSetting(key, settingUpdate, userId, isAdmin));
    }

    @Override
    public ResponseEntity<SettingChangeListResponse> listSettingChanges(String key, Integer page, Integer size) {
        userContext.requireUserId();
        boolean isAdmin = userContext.hasRole("ADMIN");
        int p = page != null ? page : 0;
        int s = size != null ? size : 20;
        return ResponseEntity.ok(settingsService.listSettingChanges(key, p, s, isAdmin));
    }
}
