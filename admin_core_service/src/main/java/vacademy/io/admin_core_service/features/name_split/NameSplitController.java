package vacademy.io.admin_core_service.features.name_split;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingAccessGuard;
import vacademy.io.common.auth.model.CustomUserDetails;

/**
 * Custom Field settings: "Separate first and last name".
 *
 * <p>Read by the admin app; the learner app reads the same data from the institute's
 * public settings ({@code setting.NAME_SPLIT_SETTING.data}).
 */
@RestController
@RequestMapping("/admin-core-service/institute/v1/custom-field/name-split")
@RequiredArgsConstructor
public class NameSplitController {

    private final NameSplitSettingService nameSplitSettingService;
    private final InstituteSettingAccessGuard instituteSettingAccessGuard;

    @GetMapping
    public ResponseEntity<NameSplitSetting> get(@RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("instituteId") String instituteId) {
        instituteSettingAccessGuard.requireCanWrite(userDetails, instituteId,
                InstituteSettingAccessGuard.CUSTOM_FIELD_SETTING_KEY);
        return ResponseEntity.ok(nameSplitSettingService.getSetting(instituteId));
    }

    @PostMapping
    @Auditable(
            entityType = "INSTITUTE_SETTING",
            action = "UPDATE",
            entityIdExpr = "#instituteId",
            descriptionExpr = "(#enabled ? 'turned on' : 'turned off') + ' separate first and last name'")
    public ResponseEntity<NameSplitSetting> update(@RequestAttribute("user") CustomUserDetails userDetails,
            @RequestParam("instituteId") String instituteId,
            @RequestParam("enabled") boolean enabled) {
        instituteSettingAccessGuard.requireCanWrite(userDetails, instituteId,
                InstituteSettingAccessGuard.CUSTOM_FIELD_SETTING_KEY);
        return ResponseEntity.ok(nameSplitSettingService.update(instituteId, enabled));
    }
}
