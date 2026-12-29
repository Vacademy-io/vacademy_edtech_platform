package vacademy.io.admin_core_service.features.live_session.provider.manager;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The generic Vacademy Meet host link saved at room creation is left out of staff responses only
 * for a class that hides students from its host; every other link is returned as before.
 */
class BbbStoredHostLinkTest {

    private static final String LINK = "https://meet.example/bigbluebutton/api/join?role=MODERATOR";

    private static String settingJson(String data) {
        return "{\"setting\":{\"LIVE_SESSION_SETTING\":{\"key\":\"LIVE_SESSION_SETTING\",\"data\":" + data + "}}}";
    }

    /** No database: the class and the institute setting come from the test. */
    private static final class Fixture extends BbbStoredHostLink {
        LiveSession session;
        SessionSchedule schedule;
        RuntimeException scheduleError;
        String setting;
        RuntimeException settingError;
        int sessionLoads;
        int settingLoads;

        Fixture() {
            super(null, null, null);
        }

        @Override
        SessionSchedule loadSchedule(String scheduleId) {
            if (scheduleError != null) {
                throw scheduleError;
            }
            return schedule;
        }

        @Override
        LiveSession loadSession(String sessionId) {
            sessionLoads++;
            return session;
        }

        @Override
        String loadInstituteSetting(String instituteId) {
            settingLoads++;
            if (settingError != null) {
                throw settingError;
            }
            return setting;
        }
    }

    private static Fixture meetClass(String bbbConfigJson, String setting) {
        Fixture f = new Fixture();
        f.session = new LiveSession();
        f.session.setLinkType("bbb");
        f.session.setInstituteId("inst-1");
        f.session.setBbbConfigJson(bbbConfigJson);
        f.setting = setting;
        f.schedule = new SessionSchedule();
        f.schedule.setId("d-1");
        f.schedule.setSessionId("s-1");
        return f;
    }

    @Test
    @DisplayName("Meet class that hides names from its host: link left out")
    void hiddenNamesDropLink() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        assertNull(f.forSession("s-1").visibleOrNull(LINK, "BBB_MEETING"));
    }

    @Test
    @DisplayName("Meet class that hides only the count: link left out")
    void hiddenCountDropsLink() {
        Fixture f = meetClass(null, settingJson("{\"defaultBbbHostShowParticipantCount\":false}"));
        assertNull(f.forSession("s-1").visibleOrNull(LINK, null));
    }

    @Test
    @DisplayName("Meet class that hides nothing (old classes, untouched setting): link kept")
    void nothingHiddenKeepsLink() {
        assertEquals(LINK, meetClass(null, null).forSession("s-1").visibleOrNull(LINK, "bbb"));
        assertEquals(LINK, meetClass("{\"record\":true}", settingJson("{\"defaultBbbLayout\":\"FOCUS\"}"))
                .forSession("s-1").visibleOrNull(LINK, "bbb"));
        // The class turned it back on over an institute that hides names.
        assertEquals(LINK, meetClass("{\"host_show_participant_list\":true}",
                settingJson("{\"defaultBbbHostShowParticipantList\":false}"))
                .forSession("s-1").visibleOrNull(LINK, "bbb"));
    }

    @Test
    @DisplayName("Zoom / Zoho dates keep their link with no lookup")
    void otherProvidersUntouched() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        BbbStoredHostLink.ForSession check = f.forSession("s-1");
        assertEquals(LINK, check.visibleOrNull(LINK, "zoom"));
        assertEquals(LINK, check.visibleOrNull(LINK, "zoho"));
        assertEquals(0, f.sessionLoads);
        assertEquals(0, f.settingLoads);
    }

    @Test
    @DisplayName("date without its own type follows the class's type")
    void dateTypeFallsBackToClass() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        f.session.setLinkType("zoom");
        assertEquals(LINK, f.forSession("s-1").visibleOrNull(LINK, ""));
        f.session.setLinkType("bbb_meeting");
        assertNull(f.forSession("s-1").visibleOrNull(LINK, ""));
    }

    @Test
    @DisplayName("no link, missing class or no session id: returned as is")
    void nothingToCheck() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        assertNull(f.forSession("s-1").visibleOrNull(null, "bbb"));
        assertEquals("", f.forSession("s-1").visibleOrNull("", "bbb"));
        assertEquals(LINK, f.forSession(null).visibleOrNull(LINK, "bbb"));
        f.session = null;
        assertEquals(LINK, f.forSession("s-1").visibleOrNull(LINK, null));
    }

    @Test
    @DisplayName("setting cannot be read for a Meet class: link left out (no screen uses it)")
    void settingErrorDropsLink() {
        Fixture f = meetClass(null, null);
        f.settingError = new IllegalStateException("db down");
        assertNull(f.forSession("s-1").visibleOrNull(LINK, "bbb"));
    }

    @Test
    @DisplayName("many dates of one class: the class and institute are read once")
    void readsOncePerClass() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        BbbStoredHostLink.ForSession check = f.forSession("s-1");
        for (int i = 0; i < 50; i++) {
            assertNull(check.visibleOrNull(LINK, "bbb"));
        }
        assertEquals(1, f.sessionLoads);
        assertEquals(1, f.settingLoads);
    }

    @Test
    @DisplayName("by date: the date's own type decides, else the class's; UNKNOWN placeholder = none")
    void byDateOwnType() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        f.schedule.setLinkType("bbb");
        assertNull(f.visibleOrNullForSchedule(LINK, "d-1", null));
        f.schedule.setLinkType("zoom");
        assertEquals(LINK, f.visibleOrNullForSchedule(LINK, "d-1", null));
        f.schedule.setLinkType("UNKNOWN");
        assertNull(f.visibleOrNullForSchedule(LINK, "d-1", null));
        // A Meet date of a class that has since moved to Zoom still loses its Meet link.
        f.session.setLinkType("zoom");
        f.schedule.setLinkType("bbb_meeting");
        assertNull(f.visibleOrNullForSchedule(LINK, "d-1", null));
    }

    @Test
    @DisplayName("by date: the provider that answered overrides the stored type")
    void byDateOverride() {
        Fixture f = meetClass("{\"host_show_participant_count\":false}", null);
        f.schedule.setLinkType("UNKNOWN");
        f.session.setLinkType(null);
        assertNull(f.visibleOrNullForSchedule(LINK, "d-1", "bbb"));
        assertEquals(LINK, f.visibleOrNullForSchedule(LINK, "d-1", "zoho"));
    }

    @Test
    @DisplayName("by date: missing date, unreadable date, no link or no id: returned as is")
    void byDateNothingToCheck() {
        Fixture f = meetClass("{\"host_show_participant_list\":false}", null);
        assertNull(f.visibleOrNullForSchedule(null, "d-1", null));
        assertEquals(LINK, f.visibleOrNullForSchedule(LINK, null, null));
        f.schedule = null;
        assertEquals(LINK, f.visibleOrNullForSchedule(LINK, "d-1", null));
        f.scheduleError = new IllegalStateException("db down");
        assertEquals(LINK, f.visibleOrNullForSchedule(LINK, "d-1", null));
    }
}
