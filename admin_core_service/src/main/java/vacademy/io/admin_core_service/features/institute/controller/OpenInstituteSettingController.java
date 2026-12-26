package vacademy.io.admin_core_service.features.institute.controller;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.config.cache.CacheScope;
import vacademy.io.admin_core_service.config.cache.ClientCacheable;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

/**
 * Public (unauthenticated) read of the STUDENT_DISPLAY_SETTINGS blob so the pre-login
 * course-catalogue pages can honour learner-facing display toggles (e.g. whether the
 * Teachers/Instructors section is shown). Deliberately exposes ONLY this one display-only
 * setting key — never arbitrary keys — so no sensitive institute config leaks. Lives under
 * /admin-core-service/open/** so it bypasses auth (see ApplicationSecurityConfig whitelist).
 */
@Slf4j
@RestController
@RequestMapping("/admin-core-service/open/institute/setting/v1")
public class OpenInstituteSettingController {

    private static final String STUDENT_DISPLAY_SETTINGS = "STUDENT_DISPLAY_SETTINGS";

    @Autowired
    private InstituteRepository instituteRepository;

    @Autowired
    private InstituteSettingService instituteSettingService;

    @GetMapping("/student-display")
    @ClientCacheable(maxAgeSeconds = 300, scope = CacheScope.PUBLIC)
    public ResponseEntity<Object> getStudentDisplaySettings(@RequestParam("instituteId") String instituteId) {
        Institute institute = instituteRepository.findById(instituteId)
                .orElseThrow(() -> new VacademyException("Institute Not Found"));
        // Returns the setting's `data` object, or null when the institute never configured it.
        Object data = instituteSettingService.getSettingData(institute, STUDENT_DISPLAY_SETTINGS);
        return ResponseEntity.ok(data);
    }

    private static final String GTM_SETTING = "GTM_SETTING";
    private static final Pattern GTM_ID = Pattern.compile("^GTM-[A-Z0-9]+$");
    private static final Pattern GA4_ID = Pattern.compile("^G-[A-Z0-9]+$");
    private static final Pattern PIXEL_ID = Pattern.compile("^[0-9]{6,20}$");

    /**
     * The institute's own analytics ids for the public pages (invite links, audience
     * forms, product pages, invoice payment), read from the GTM_SETTING blob.
     *
     * Only the three ids are returned, never the rest of the blob, and only when the
     * institute switched tracking on. Each id is format-checked before it leaves,
     * because the learner app injects it into a script URL. These ids are public by
     * nature (they sit in every page's source), so nothing secret is exposed.
     *
     * Never fails: an unknown institute or a malformed blob answers an empty object,
     * since analytics must not break a page that is otherwise fine.
     */
    @GetMapping("/public-tracking")
    @ClientCacheable(maxAgeSeconds = 300, scope = CacheScope.PUBLIC)
    public ResponseEntity<Map<String, String>> getPublicTrackingIds(@RequestParam("instituteId") String instituteId) {
        Map<String, String> ids = new LinkedHashMap<>();
        try {
            Optional<Institute> institute = instituteRepository.findById(instituteId);
            if (institute.isEmpty()) return ResponseEntity.ok(ids);
            Object data = instituteSettingService.getSettingData(institute.get(), GTM_SETTING);
            if (!(data instanceof Map<?, ?> setting) || !Boolean.TRUE.equals(setting.get("enabled"))) {
                return ResponseEntity.ok(ids);
            }
            putIfValid(ids, "gtmContainerId", setting.get("containerId"), GTM_ID);
            putIfValid(ids, "ga4MeasurementId", setting.get("ga4MeasurementId"), GA4_ID);
            putIfValid(ids, "metaPixelId", setting.get("metaPixelId"), PIXEL_ID);
        } catch (Exception e) {
            log.debug("Public tracking ids unavailable for institute {}: {}", instituteId, e.getMessage());
        }
        return ResponseEntity.ok(ids);
    }

    private static void putIfValid(Map<String, String> out, String key, Object raw, Pattern format) {
        if (raw == null) return;
        String value = raw.toString().trim().toUpperCase();
        if (format.matcher(value).matches()) out.put(key, value);
    }
}
