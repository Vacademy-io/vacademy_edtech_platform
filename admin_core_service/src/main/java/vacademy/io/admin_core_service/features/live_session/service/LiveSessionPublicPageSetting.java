package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The public registration page template of an institute: the {@code publicPage} object inside
 * {@code LIVE_SESSION_SETTING}. The open registration-data endpoint hands it to the learner app,
 * which renders the chosen template instead of the fixed layout.
 *
 * Shape: {@code mode} (builtin | custom | site), {@code templateId}, {@code customHtml},
 * {@code customCss}, {@code siteTag}, {@code pageRoute} and {@code labels} (heading and button
 * text overrides). Only these keys are passed on, and only string values: the endpoint is open,
 * so nothing else in the setting may leak through it.
 *
 * Anything unusable (absent, not an object, mode missing, "default" or unknown, unparseable)
 * answers null, meaning "keep the fixed layout". A bad setting must never fail registration.
 */
final class LiveSessionPublicPageSetting {

    static final String FIELD = "publicPage";
    static final int MAX_HTML = 200_000;
    static final int MAX_CSS = 150_000;

    private static final Set<String> MODES = Set.of("builtin", "custom", "site");
    private static final Set<String> TEXT_KEYS = Set.of("templateId", "siteTag", "pageRoute");

    private LiveSessionPublicPageSetting() {
    }

    /** From the LIVE_SESSION_SETTING data object (a Map, a JsonNode or a JSON string). */
    static Map<String, Object> from(Object settingData, ObjectMapper mapper) {
        if (settingData == null) {
            return null;
        }
        try {
            Object source = settingData instanceof CharSequence
                    ? mapper.readValue(settingData.toString(), Map.class)
                    : settingData;
            Map<?, ?> setting = mapper.convertValue(source, Map.class);
            return setting == null ? null : normalise(setting.get(FIELD));
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, Object> normalise(Object raw) {
        if (!(raw instanceof Map<?, ?> page)) {
            return null;
        }
        Object mode = page.get("mode");
        if (!(mode instanceof String m) || !MODES.contains(m)) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", m);
        for (String key : TEXT_KEYS) {
            if (page.get(key) instanceof String s && !s.isBlank()) {
                out.put(key, s.trim());
            }
        }
        putCapped(out, "customHtml", page.get("customHtml"), MAX_HTML);
        putCapped(out, "customCss", page.get("customCss"), MAX_CSS);
        if (page.get("labels") instanceof Map<?, ?> labels) {
            Map<String, String> clean = new LinkedHashMap<>();
            labels.forEach((k, v) -> {
                if (k instanceof String key && v instanceof String value && !value.isBlank()) {
                    clean.put(key, value);
                }
            });
            if (!clean.isEmpty()) {
                out.put("labels", clean);
            }
        }
        return out;
    }

    private static void putCapped(Map<String, Object> out, String key, Object value, int max) {
        if (value instanceof String s && !s.isBlank()) {
            out.put(key, s.length() > max ? s.substring(0, max) : s);
        }
    }
}
