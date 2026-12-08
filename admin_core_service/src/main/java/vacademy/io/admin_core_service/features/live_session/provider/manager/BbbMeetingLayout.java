package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Optional;
import java.util.Set;

/**
 * The layout a Vacademy Meet class starts in (BBB's "Manage layout" choices), sent as
 * the {@code meetingLayout} create parameter.
 *
 * The class's own {@code bbb_config.default_layout} wins, then the institute's
 * {@code LIVE_SESSION_SETTING.defaultBbbLayout}. Anything else (including "DEFAULT")
 * means no choice: the parameter is left out and the BBB server's default applies.
 */
final class BbbMeetingLayout {

    private static final String SETTING_FIELD = "defaultBbbLayout";

    private static final Set<String> LAYOUTS =
            Set.of("PRESENTATION_FOCUS", "SMART_LAYOUT", "VIDEO_FOCUS", "CUSTOM_LAYOUT");

    private BbbMeetingLayout() {
    }

    static Optional<String> resolve(Object classChoice, String instituteSettingJson, ObjectMapper mapper) {
        if (classChoice != null && LAYOUTS.contains(classChoice.toString())) {
            return Optional.of(classChoice.toString());
        }
        if (instituteSettingJson == null || !instituteSettingJson.contains(SETTING_FIELD)) {
            return Optional.empty();
        }
        try {
            String choice = mapper.readTree(instituteSettingJson)
                    .path("setting").path("LIVE_SESSION_SETTING").path("data").path(SETTING_FIELD).asText("");
            return LAYOUTS.contains(choice) ? Optional.of(choice) : Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
