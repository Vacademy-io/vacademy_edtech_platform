package vacademy.io.admin_core_service.features.institute.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.dto.settings.InstituteSettingDto;
import vacademy.io.admin_core_service.features.institute.dto.settings.SettingDto;
import vacademy.io.admin_core_service.features.institute.dto.settings.naming.NameSettingRequest;
import vacademy.io.admin_core_service.features.institute.manager.InstituteSettingManager;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingAccessGuard;
import vacademy.io.admin_core_service.features.institute.service.setting.PlatformOwnedSettingFields;
import vacademy.io.admin_core_service.features.institute.util.PublicSettingRedactor;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/admin-core-service/institute/setting/v1")
public class InstituteSettingController {

    @Autowired
    InstituteSettingManager instituteSettingManager;

    // Every write checks the caller against the institute and the key (see the guard for the
    // rule). The per-key reads (/get, /data) stay open for ordinary keys: learner surfaces and
    // ai_service read them with the caller's own token. Keys holding provider credentials
    // (WhatsApp, SMTP, LMS, AI video) need staff to read. The whole-blob reads (/all, /raw) need
    // staff. None of these answers holds a login or a key: those are blanked.
    @Autowired
    InstituteSettingAccessGuard instituteSettingAccessGuard;

    @Autowired
    PlatformOwnedSettingFields platformOwnedSettingFields;

    // ========================= SAVE/UPDATE ENDPOINTS =========================
    
    @PostMapping("/create-name-setting")
    @Auditable(
            entityType = "INSTITUTE_SETTING",
            action = "CREATE",
            entityIdExpr = "#instituteId",
            descriptionExpr = "'created naming settings'")
    public ResponseEntity<String> newNamingSetting(@RequestAttribute("user")CustomUserDetails userDetails,
                                                   @RequestParam("instituteId") String instituteId,
                                                   @RequestBody NameSettingRequest request){
        instituteSettingAccessGuard.requireCanWrite(userDetails, instituteId, InstituteSettingAccessGuard.NAMING_SETTING_KEY);
        return instituteSettingManager.createNewNamingSetting(userDetails, instituteId, request);
    }

    @PostMapping("/update-name-setting")
    @Auditable(
            entityType = "INSTITUTE_SETTING",
            action = "UPDATE",
            entityIdExpr = "#instituteId",
            descriptionExpr = "'updated naming settings'",
            captureBefore = "@instituteSettingManager.getSettingData(#userDetails, #instituteId, 'NAMING_SETTING').body")
    public ResponseEntity<String> updateNamingSetting(@RequestAttribute("user")CustomUserDetails userDetails,
                                                   @RequestParam("instituteId") String instituteId,
                                                   @RequestBody NameSettingRequest request){
        instituteSettingAccessGuard.requireCanWrite(userDetails, instituteId, InstituteSettingAccessGuard.NAMING_SETTING_KEY);
        return instituteSettingManager.updateNamingSetting(userDetails, instituteId, request);
    }

    // Unified API for any setting key - handles both create and update
    // Supports: NAME_SETTING, COURSE_SETTING, CERTIFICATE_SETTING, CHATBOT_SETTING, etc.
    @PostMapping("/save-setting")
    @Auditable(
            entityType = "INSTITUTE_SETTING",
            action = "UPDATE",
            entityIdExpr = "#instituteId",
            descriptionExpr = "'updated ' + #settingKey?.toLowerCase()?.replace('_', ' ')",
            captureBefore = "@instituteSettingManager.getSettingData(#userDetails, #instituteId, #settingKey).body")
    public ResponseEntity<String> saveSetting(@RequestAttribute("user")CustomUserDetails userDetails,
                                              @RequestParam("instituteId") String instituteId,
                                              @RequestParam("settingKey") String settingKey,
                                              @RequestBody GenericSettingRequest request){
        instituteSettingAccessGuard.requireCanWrite(userDetails, instituteId, settingKey);
        if (!instituteSettingAccessGuard.isSuperAdmin(userDetails)) {
            // Platform limits inside tenant settings (the AI-call daily cap) keep their stored value.
            platformOwnedSettingFields.keepStoredValues(instituteId, settingKey, request);
        }
        return instituteSettingManager.saveGenericSetting(userDetails, instituteId, settingKey, request);
    }

    // ========================= GET ENDPOINTS =========================

    // Get all settings for an institute
    @GetMapping("/all")
    public ResponseEntity<InstituteSettingDto> getAllSettings(@RequestAttribute("user")CustomUserDetails userDetails,
                                                             @RequestParam("instituteId") String instituteId){
        instituteSettingAccessGuard.requireCanReadAll(userDetails, instituteId);
        InstituteSettingDto settings = instituteSettingManager.getAllSettings(userDetails, instituteId).getBody();
        if (settings == null || settings.getSetting() == null) {
            return ResponseEntity.ok(settings);
        }
        Map<String, SettingDto> shown = new LinkedHashMap<>();
        settings.getSetting().forEach((key, setting) -> shown.put(key, withoutCredentials(key, setting)));
        return ResponseEntity.ok(new InstituteSettingDto(settings.getInstituteId(), shown));
    }

    // Get a specific setting by key
    @GetMapping("/get")
    public ResponseEntity<SettingDto> getSpecificSetting(@RequestAttribute("user")CustomUserDetails userDetails,
                                                         @RequestParam("instituteId") String instituteId,
                                                         @RequestParam("settingKey") String settingKey){
        instituteSettingAccessGuard.requireCanReadKey(userDetails, instituteId, settingKey);
        ResponseEntity<SettingDto> setting = instituteSettingManager.getSpecificSetting(userDetails, instituteId, settingKey);
        return InstituteSettingAccessGuard.isSecretKey(settingKey)
                ? ResponseEntity.ok(withoutCredentials(settingKey, setting.getBody()))
                : setting;
    }

    // Get only the data part of a specific setting
    @GetMapping("/data")
    public ResponseEntity<Object> getSettingData(@RequestAttribute("user")CustomUserDetails userDetails,
                                                 @RequestParam("instituteId") String instituteId,
                                                 @RequestParam("settingKey") String settingKey){
        instituteSettingAccessGuard.requireCanReadKey(userDetails, instituteId, settingKey);
        ResponseEntity<Object> data = instituteSettingManager.getSettingData(userDetails, instituteId, settingKey);
        return InstituteSettingAccessGuard.isSecretKey(settingKey)
                ? ResponseEntity.ok(PublicSettingRedactor.redactValue(data.getBody()))
                : data;
    }

    // Get raw JSON string (for backward compatibility)
    @GetMapping("/raw")
    public ResponseEntity<String> getSettingsAsRawJson(@RequestAttribute("user")CustomUserDetails userDetails,
                                                       @RequestParam("instituteId") String instituteId){
        instituteSettingAccessGuard.requireCanReadAll(userDetails, instituteId);
        return ResponseEntity.ok(PublicSettingRedactor.redact(
                instituteSettingManager.getSettingsAsRawJson(userDetails, instituteId).getBody()));
    }

    /** The setting as staff see it: a provider's login or key is blanked. */
    private static SettingDto withoutCredentials(String settingKey, SettingDto setting) {
        if (setting == null || !InstituteSettingAccessGuard.isSecretKey(settingKey)) {
            return setting;
        }
        SettingDto shown = new SettingDto();
        shown.setKey(setting.getKey());
        shown.setName(setting.getName());
        shown.setData(PublicSettingRedactor.redactValue(setting.getData()));
        return shown;
    }

}
