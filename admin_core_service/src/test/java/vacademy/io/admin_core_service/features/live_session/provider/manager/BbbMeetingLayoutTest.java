package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BbbMeetingLayoutTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String institute(String layout) {
        return "{\"setting\":{\"LIVE_SESSION_SETTING\":{\"key\":\"LIVE_SESSION_SETTING\",\"data\":"
                + "{\"defaultBbbLayout\":\"" + layout + "\"}}}}";
    }

    private Optional<String> resolve(Object classChoice, String setting) {
        return BbbMeetingLayout.resolve(classChoice, setting, mapper);
    }

    @Test
    @DisplayName("the class's own choice wins over the institute's")
    void classWins() {
        assertEquals(Optional.of("SMART_LAYOUT"), resolve("SMART_LAYOUT", institute("PRESENTATION_FOCUS")));
    }

    @Test
    @DisplayName("class without a choice follows the institute")
    void instituteFallback() {
        for (Object classChoice : new Object[] {null, "DEFAULT", ""}) {
            assertEquals(Optional.of("PRESENTATION_FOCUS"), resolve(classChoice, institute("PRESENTATION_FOCUS")));
        }
    }

    @Test
    @DisplayName("nothing chosen, unknown or unreadable: no layout, so the server default applies")
    void noChoice() {
        assertEquals(Optional.empty(), resolve(null, null));
        assertEquals(Optional.empty(), resolve(null, "{\"setting\":{}}"));
        assertEquals(Optional.empty(), resolve(null, institute("DEFAULT")));
        assertEquals(Optional.empty(), resolve("NOT_A_LAYOUT", institute("ALSO_NOT")));
        assertEquals(Optional.empty(), resolve(null, "defaultBbbLayout is not json"));
    }

    @Test
    @DisplayName("where the AI teaches she has the room, and cameras stay in view: any other choice gives way")
    void aiTeacher() {
        for (String keeps : new String[] {"SMART_LAYOUT", "CUSTOM_LAYOUT"}) {
            assertEquals(keeps, BbbMeetingLayout.forAiTeacher(Optional.of(keeps)));
        }
        for (String gives : new String[] {"VIDEO_FOCUS", "PRESENTATION_FOCUS"}) {
            assertEquals("CUSTOM_LAYOUT", BbbMeetingLayout.forAiTeacher(Optional.of(gives)));
        }
        assertEquals("CUSTOM_LAYOUT", BbbMeetingLayout.forAiTeacher(Optional.empty()));
    }
}
