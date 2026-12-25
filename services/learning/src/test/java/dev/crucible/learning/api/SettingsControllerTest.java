package dev.crucible.learning.api;

import dev.crucible.learning.application.SettingsService;
import dev.crucible.learning.domain.SettingEntity;
import dev.crucible.learning.domain.SettingHistoryEntity;
import dev.crucible.learning.infrastructure.persistence.SettingHistoryRepository;
import dev.crucible.learning.infrastructure.persistence.SettingRepository;
import dev.crucible.learning.infrastructure.security.UserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class SettingsControllerTest {

    private MockMvc mockMvc;

    @Mock
    private SettingRepository settingRepository;
    @Mock
    private SettingHistoryRepository settingHistoryRepository;
    @Mock
    private UserContext userContext;

    private final UUID adminId = UUID.randomUUID();
    private final UUID instructorId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        SettingsService settingsService = new SettingsService(settingRepository, settingHistoryRepository);
        SettingsController controller = new SettingsController(settingsService, userContext);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("AC_P1_1 BR_M3_23: ADMIN đọc đủ 5 tham số M3; tham số chưa sửa không có updatedAt/updatedBy")
    void listSettings_returnsAllFiveForAdmin() throws Exception {
        when(userContext.requireUserId()).thenReturn(adminId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);
        when(settingRepository.findAll()).thenReturn(List.of(
                new SettingEntity("exam.maxDurationMinutes", new BigDecimal("180.0000")),
                new SettingEntity("exam.autoCompensationMaxMinutes", new BigDecimal("15.0000"))
        ));

        mockMvc.perform(get("/v1/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(5))
                .andExpect(jsonPath("$.items[0].key").value("exam.maxDurationMinutes"))
                .andExpect(jsonPath("$.items[0].value").value(180))
                .andExpect(jsonPath("$.items[0].defaultValue").value(180))
                .andExpect(jsonPath("$.items[0].minimum").value(30))
                .andExpect(jsonPath("$.items[0].maximum").value(300))
                .andExpect(jsonPath("$.items[0].unit").value("MINUTES"))
                .andExpect(jsonPath("$.items[0].updatedAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].updatedBy").doesNotExist())
                .andExpect(jsonPath("$.items[4].key").value("regrade.defaultWindowDays"))
                .andExpect(jsonPath("$.items[4].unit").value("DAYS"));
    }

    @Test
    @DisplayName("BR_M3_23: Vai trò khác ADMIN gọi /v1/settings nhận 403 FORBIDDEN")
    void settingsEndpoints_nonAdminReturns403() throws Exception {
        when(userContext.requireUserId()).thenReturn(instructorId);
        when(userContext.hasRole("ADMIN")).thenReturn(false);

        mockMvc.perform(get("/v1/settings"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":45}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get("/v1/settings/exam.extraTimeMaxMinutes/history"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("BR_M3_23: Khóa không thuộc 5 tham số M3 trả 404 NOT_FOUND")
    void unknownKey_returns404() throws Exception {
        when(userContext.requireUserId()).thenReturn(adminId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);

        mockMvc.perform(put("/v1/settings/unknown.key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":10}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        mockMvc.perform(get("/v1/settings/unknown.key/history"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("AC_P1_2 BR_M3_23: Giá trị ngoài khoảng hoặc không nguyên trả 422 SETTING_OUT_OF_RANGE")
    void outOfRangeOrNonInteger_returns422() throws Exception {
        when(userContext.requireUserId()).thenReturn(adminId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);

        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":121}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SETTING_OUT_OF_RANGE"));

        mockMvc.perform(put("/v1/settings/exam.waitingRoomMinutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":4}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SETTING_OUT_OF_RANGE"));

        mockMvc.perform(put("/v1/settings/exam.autoCompensationMaxMinutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":15.5}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SETTING_OUT_OF_RANGE"));

        verify(settingHistoryRepository, never()).save(any());
    }

    @Test
    @DisplayName("CR-DOC-03 mục 3.6 AC_P1_3: Sửa bằng giá trị hiện hành không ghi lịch sử; sửa khác giá trị ghi settings_history")
    void updateSetting_sameValueSkipsHistory_changedValueWritesHistory() throws Exception {
        when(userContext.requireUserId()).thenReturn(adminId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);

        SettingEntity existing = new SettingEntity("exam.extraTimeMaxMinutes", new BigDecimal("30.0000"));
        when(settingRepository.findById("exam.extraTimeMaxMinutes")).thenReturn(Optional.of(existing));

        // 1. Giá trị không đổi -> không ghi lịch sử
        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":30}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(30))
                .andExpect(jsonPath("$.updatedBy").doesNotExist());

        verify(settingRepository, never()).save(any());
        verify(settingHistoryRepository, never()).save(any());

        // 2. Giá trị đổi 30 -> 45 -> cập nhật settings và chèn settings_history
        when(settingRepository.save(any(SettingEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(settingHistoryRepository.save(any(SettingHistoryEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        mockMvc.perform(put("/v1/settings/exam.extraTimeMaxMinutes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"value\":45}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(45))
                .andExpect(jsonPath("$.updatedBy").value(adminId.toString()));

        ArgumentCaptor<SettingHistoryEntity> captor = ArgumentCaptor.forClass(SettingHistoryEntity.class);
        verify(settingHistoryRepository).save(captor.capture());
        assertThat(captor.getValue().getOldValue()).isEqualByComparingTo("30");
        assertThat(captor.getValue().getNewValue()).isEqualByComparingTo("45");
        assertThat(captor.getValue().getChangedBy()).isEqualTo(adminId);
    }

    @Test
    @DisplayName("AC_P1_3: Tra cứu lịch sử thay đổi trả về đúng định dạng SettingChange")
    void listSettingChanges_returnsHistoryItems() throws Exception {
        when(userContext.requireUserId()).thenReturn(adminId);
        when(userContext.hasRole("ADMIN")).thenReturn(true);

        SettingHistoryEntity h = new SettingHistoryEntity(
                "regrade.defaultWindowDays",
                BigDecimal.valueOf(7),
                BigDecimal.valueOf(14),
                Instant.parse("2026-12-24T02:00:00Z"),
                adminId
        );
        when(settingHistoryRepository.findByKeyOrderByChangedAtDescIdDesc(eq("regrade.defaultWindowDays"), any(Pageable.class)))
                .thenReturn(List.of(h));

        mockMvc.perform(get("/v1/settings/regrade.defaultWindowDays/history?page=0&size=10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].key").value("regrade.defaultWindowDays"))
                .andExpect(jsonPath("$.items[0].oldValue").value(7))
                .andExpect(jsonPath("$.items[0].newValue").value(14))
                .andExpect(jsonPath("$.items[0].changedBy").value(adminId.toString()));
    }
}
