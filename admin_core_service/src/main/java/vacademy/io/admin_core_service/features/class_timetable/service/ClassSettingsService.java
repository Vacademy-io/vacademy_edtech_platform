package vacademy.io.admin_core_service.features.class_timetable.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashKind;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.ClashPolicy;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.util.EnumMap;
import java.util.Map;

/**
 * The class part of {@code LIVE_SESSION_SETTING}: {@code deliveryMode}, {@code clashPolicy} and
 * {@code teacherGraceMinutes}. An institute that has set none is online with clash checks off.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ClassSettingsService {

    private static final String SETTING_KEY = "LIVE_SESSION_SETTING";
    private static final int DEFAULT_GRACE_MINUTES = 5;

    private final InstituteSettingService instituteSettingService;
    private final ObjectMapper objectMapper;

    /** Unreadable settings count as off: they must never stop a class being scheduled. */
    public Map<ClashKind, ClashPolicy> clashPolicy(String instituteId) {
        JsonNode settings = read(instituteId);
        String institute = settings.path("deliveryMode").asText("ONLINE");
        ClashPolicy fallback = "OFFLINE".equals(institute) || "HYBRID".equals(institute)
                ? ClashPolicy.WARN : ClashPolicy.OFF;
        Map<ClashKind, ClashPolicy> policy = new EnumMap<>(ClashKind.class);
        for (ClashKind kind : ClashKind.values()) {
            policy.put(kind, parse(settings.path("clashPolicy").path(kind.name().toLowerCase()).asText(""), fallback));
        }
        return policy;
    }

    /** How many minutes after the start a teacher still counts as on time. */
    public int teacherGraceMinutes(String instituteId) {
        int minutes = read(instituteId).path("teacherGraceMinutes").asInt(DEFAULT_GRACE_MINUTES);
        return minutes < 0 || minutes > 60 ? DEFAULT_GRACE_MINUTES : minutes;
    }

    private static ClashPolicy parse(String value, ClashPolicy fallback) {
        for (ClashPolicy policy : ClashPolicy.values()) {
            if (policy.name().equalsIgnoreCase(value)) {
                return policy;
            }
        }
        return fallback;
    }

    private JsonNode read(String instituteId) {
        try {
            Object raw = StringUtils.hasText(instituteId)
                    ? instituteSettingService.getSettingByInstituteIdAndKey(instituteId, SETTING_KEY) : null;
            if (raw != null) {
                return objectMapper.valueToTree(raw);
            }
        } catch (Exception e) {
            log.warn("class_timetable.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
        }
        return objectMapper.createObjectNode();
    }
}
