package vacademy.io.admin_core_service.features.slide_simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.institute.entity.Institute;

/**
 * The percentage at which the learner app shows a slide as complete. Each institute sets
 * its own (Settings, Learner Activity); it is 80 until an institute changes it. The app
 * reads the setting itself and compares every slide's progress with it, so a number
 * stored for a slide means "complete" or not only against this line.
 *
 * <p>Read the way the app reads it: a value that is missing or is not a number gives the
 * default, and anything else is brought into 1 to 100.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class SlideCompletionLine {

    static final String SETTING_KEY = "LEARNER_TRACKING_SETTING";
    static final double DEFAULT = 80.0;
    static final double LOWEST = 1.0;
    static final double HIGHEST = 100.0;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstituteRepository instituteRepository;
    private final InstituteSettingService instituteSettingService;

    /** Never fails: whatever cannot be read gives the default. */
    public double of(String instituteId) {
        if (!StringUtils.hasText(instituteId)) return DEFAULT;
        try {
            Institute institute = instituteRepository.findById(instituteId).orElse(null);
            if (institute == null) return DEFAULT;
            Object data = instituteSettingService.getSettingData(institute, SETTING_KEY);
            if (data == null) return DEFAULT;
            JsonNode line = MAPPER.valueToTree(data).path("completion").path("slideCompletionThresholdPercent");
            if (!line.isNumber() || !Double.isFinite(line.asDouble())) return DEFAULT;
            return Math.min(HIGHEST, Math.max(LOWEST, line.asDouble()));
        } catch (RuntimeException e) {
            log.warn("[slide-sim] completion line of institute {} not read, using {}", instituteId, DEFAULT, e);
            return DEFAULT;
        }
    }
}
