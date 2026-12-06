package vacademy.io.admin_core_service.features.institute.service.setting;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.institute.dto.settings.GenericSettingRequest;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fields inside a tenant-writable setting that only Vacademy staff may change.
 *
 * <p>Some keys must stay writable by institute staff as a whole (the AI calling settings page
 * saves AI_CALLING_SETTING), yet hold one number that is a platform spend limit: the
 * institute-wide daily AI-call cap. The generic save replaces the whole blob, so without this
 * any staff member could raise their own cap. Vacademy staff change it through
 * {@code PUT /super-admin/v1/ai-queue/call-limits/{instituteId}}.
 *
 * <p>For a non-super-admin save, each field listed here is put back to its stored value, or
 * dropped when nothing is stored. Every other field saves as sent. The admin dashboard sends
 * back the object it loaded, stored value included, so its saves are unchanged.
 */
@Component
@RequiredArgsConstructor
public class PlatformOwnedSettingFields {

    /** Setting key (upper-cased) to the fields of its {@code data} object staff may not change. */
    static final Map<String, Set<String>> FIELDS = Map.of(
            "AI_CALLING_SETTING", Set.of("maxCallsPerDay"));

    private final InstituteRepository instituteRepository;
    private final InstituteSettingService instituteSettingService;

    /** Rewrites {@code request}'s data so the platform-owned fields keep their stored values. */
    public void keepStoredValues(String instituteId, String settingKey, GenericSettingRequest request) {
        if (settingKey == null || request == null) return;
        Set<String> owned = FIELDS.get(settingKey.trim().toUpperCase(Locale.ROOT));
        if (owned == null) return;
        if (!(request.getSettingData() instanceof Map<?, ?> incoming)) return;

        Object stored = null;
        Institute institute = instituteRepository.findById(instituteId).orElse(null);
        if (institute != null) {
            stored = instituteSettingService.getSettingData(institute, settingKey.trim().toUpperCase(Locale.ROOT));
        }
        request.setSettingData(withStoredValues(incoming, stored, owned));
    }

    static Map<Object, Object> withStoredValues(Map<?, ?> incoming, Object stored, Set<String> owned) {
        Map<Object, Object> out = new LinkedHashMap<>(incoming);
        Map<?, ?> storedMap = stored instanceof Map<?, ?> m ? m : Map.of();
        for (String field : owned) {
            if (storedMap.containsKey(field)) {
                out.put(field, storedMap.get(field));
            } else {
                out.remove(field);
            }
        }
        return out;
    }
}
