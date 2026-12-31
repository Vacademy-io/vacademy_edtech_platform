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

    /**
     * The ones that give the main part the room and still show cameras, in a row above it. In VIDEO_FOCUS the main
     * part is a small box under the chat; PRESENTATION_FOCUS has the cameras under the chat, so nobody sees even
     * their own while that is closed.
     */
    private static final Set<String> ROOM_FOR_HER = Set.of("CUSTOM_LAYOUT", "SMART_LAYOUT");

    private BbbMeetingLayout() {
    }

    /**
     * For a class with the AI teacher in it. Where she gives it she is shown in the meeting's main part, and the chat
     * beside her is closed. Where a person teaches she is in a panel beside the class, and has the main part while they
     * call her: in VIDEO_FOCUS that panel loses its lower half to the box with the main part, and a question's last
     * choices with it. A choice that does not suit that, or none (the server's own default does not either), gives way.
     */
    static String forAiTeacher(Optional<String> resolved) {
        return resolved.filter(ROOM_FOR_HER::contains).orElse("CUSTOM_LAYOUT");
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
