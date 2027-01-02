package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.provider.entity.BbbServerPool;
import vacademy.io.admin_core_service.features.live_session.provider.repository.LiveSessionProviderConfigRepository;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbActivenessTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.institute.entity.Institute;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Whether the host sees students' names / count: class value, else institute Live Class setting,
 * else visible. Only the host's own join link changes; students' links and every other host
 * control stay as they were.
 */
class BbbHostViewTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String settingJson(String data) {
        return "{\"setting\":{\"LIVE_SESSION_SETTING\":{\"key\":\"LIVE_SESSION_SETTING\",\"data\":" + data + "}}}";
    }

    @Test
    @DisplayName("nothing set anywhere: host sees everything, no CSS")
    void defaultsToVisible() {
        BbbHostView view = BbbHostView.resolve(Map.of(), null, MAPPER);
        assertEquals(BbbHostView.ALL_VISIBLE, view);
        assertEquals("", view.hostCss());
    }

    @Test
    @DisplayName("institute setting applies to classes that did not choose (old classes)")
    void instituteSettingIsTheFallback() {
        String json = settingJson("{\"defaultBbbHostShowParticipantList\":false,"
                + "\"defaultBbbHostShowParticipantCount\":false}");
        assertEquals(new BbbHostView(false, false), BbbHostView.resolve(Map.of("record", true), json, MAPPER));
    }

    @Test
    @DisplayName("an institute setting that only has other keys changes nothing")
    void otherSettingsChangeNothing() {
        String json = settingJson("{\"defaultBbbHideUserList\":true,\"defaultBbbLayout\":\"VIDEO_FOCUS\"}");
        assertEquals(BbbHostView.ALL_VISIBLE, BbbHostView.resolve(Map.of(), json, MAPPER));
    }

    @Test
    @DisplayName("the class's own choice overrides the institute setting, both ways")
    void classOverridesInstitute() {
        String hidden = settingJson("{\"defaultBbbHostShowParticipantList\":false}");
        assertTrue(BbbHostView.resolve(Map.of("host_show_participant_list", true), hidden, MAPPER)
                .showParticipantList());

        String visible = settingJson("{\"defaultBbbHostShowParticipantList\":true}");
        assertFalse(BbbHostView.resolve(Map.of("host_show_participant_list", false), visible, MAPPER)
                .showParticipantList());
    }

    @Test
    @DisplayName("a null class value (saved by the typed DTO) follows the institute setting")
    void nullClassValueFollowsInstitute() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("host_show_participant_count", null);
        String json = settingJson("{\"defaultBbbHostShowParticipantCount\":false}");
        assertFalse(BbbHostView.resolve(cfg, json, MAPPER).showParticipantCount());
    }

    @Test
    @DisplayName("the old student-side 'hide user list' lock does not hide anything from the host")
    void studentLockIsSeparate() {
        assertEquals(BbbHostView.ALL_VISIBLE,
                BbbHostView.resolve(Map.of("hide_user_list", true), null, MAPPER));
    }

    @Test
    @DisplayName("broken institute JSON never blocks a join: everything stays visible")
    void brokenSettingIsIgnored() {
        assertEquals(BbbHostView.ALL_VISIBLE,
                BbbHostView.resolve(null, "{defaultBbbHostShow not json", MAPPER));
    }

    @Test
    @DisplayName("names hidden: rows, raised-hand names, talking names, Save user names, Learning dashboard")
    void hiddenListCss() {
        String css = new BbbHostView(false, true).hostCss();
        assertTrue(css.contains("[data-test=\"userListItem\"]"));
        assertTrue(css.contains("[data-test=\"talkingIndicator\"]"));
        assertTrue(css.contains("raisedHandsTitle"));
        assertTrue(css.contains("[data-test=\"downloadUserNamesList\"]"));
        assertTrue(css.contains("[data-test=\"learningDashboard\"]"));
        assertFalse(css.contains("data-test-users-count"));
    }

    @Test
    @DisplayName("count hidden: only the count and the two lists that show everyone")
    void hiddenCountCss() {
        String css = new BbbHostView(true, false).hostCss();
        assertTrue(css.contains("[data-test-users-count]"));
        assertFalse(css.contains("[data-test=\"userListItem\"]"));
        assertFalse(css.contains("talkingIndicator"));
    }

    @Test
    @DisplayName("host controls are never touched: mute all, lock viewers, breakout rooms, guests")
    void hostControlsKept() {
        String css = new BbbHostView(false, false).hostCss();
        for (String control : new String[] {"muteAll", "lockViewersButton", "createBreakoutRooms",
                "inviteUsers", "guestPolicyLabel", "waitingUsersBtn", "manageUsers", "clearStatus"}) {
            assertFalse(css.contains(control), control);
        }
    }

    @Test
    @DisplayName(":has() rules are separate, so browsers without :has() still hide the rows")
    void hasRulesAreSeparate() {
        String css = new BbbHostView(false, true).hostCss();
        for (String rule : css.split("}")) {
            if (rule.contains("userListItem\"],") && rule.contains("talkingIndicator")) {
                assertFalse(rule.contains(":has("), rule);
            }
        }
    }

    // ---- join link ---------------------------------------------------------------------------

    private BbbMeetingManager manager;
    private InstituteRepository institutes;

    @BeforeEach
    void setUp() {
        BbbServerRouter router = mock(BbbServerRouter.class);
        when(router.getServer("srv-1")).thenReturn(BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build());
        institutes = mock(InstituteRepository.class);
        manager = new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                mock(WebClient.Builder.class), institutes, mock(MediaService.class),
                router, mock(BbbActivenessTokenService.class),
                mock(BbbMediaUploadTokenService.class), mock(BbbCameraBackgroundService.class));
    }

    private String join(String role, Map<String, Object> cfg) {
        String url = manager.buildJoinUrlForUser("meet-1", "Asha", "user-1", role, "inst-1", "srv-1",
                null, null, false, null, false, cfg);
        return URLDecoder.decode(url, StandardCharsets.UTF_8);
    }

    private String joinOldOverload(String role) {
        String url = manager.buildJoinUrlForUser("meet-1", "Asha", "user-1", role, "inst-1", "srv-1",
                null, null, false, null, false);
        return URLDecoder.decode(url, StandardCharsets.UTF_8);
    }

    private void institute(String themeCode, String settingJson) {
        Institute institute = new Institute();
        institute.setId("inst-1");
        institute.setInstituteThemeCode(themeCode);
        institute.setSetting(settingJson);
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
    }

    @Test
    @DisplayName("host of a class that hides names gets the CSS, and no other new parameter")
    void hostJoinCarriesRestrictions() {
        institute(null, null);
        String url = join("MODERATOR", Map.of("host_show_participant_list", false));
        assertTrue(url.contains("userdata-bbb_custom_style="));
        assertTrue(url.contains("userListItem"));
        assertFalse(url.contains("bbb_hide_notifications"));
    }

    @Test
    @DisplayName("students' join links never change, even when the institute hides names from hosts")
    void viewerJoinUnchanged() {
        institute(null, settingJson("{\"defaultBbbHostShowParticipantList\":false}"));
        String url = join("VIEWER", Map.of("host_show_participant_list", false));
        assertFalse(url.contains("userListItem"));
        assertFalse(url.contains("bbb_custom_style"));
    }

    @Test
    @DisplayName("institute theme colours are kept exactly, host rules are appended after them")
    void themeCssKept() {
        institute("#1A73E8", null);
        String url = join("MODERATOR", Map.of("host_show_participant_count", false));
        String style = url.substring(url.indexOf("userdata-bbb_custom_style=") + 26);
        String theme = BbbMeetingManager.bbbThemeStyle("#1A73E8");
        assertTrue(style.startsWith(theme + "[data-test-users-count]"), style);
    }

    @Test
    @DisplayName("nothing set: host join link is identical to the one built before this option existed")
    void hostJoinUnchangedByDefault() {
        institute("#1A73E8", settingJson("{\"defaultBbbLayout\":\"VIDEO_FOCUS\"}"));
        String url = join("MODERATOR", Map.of("record", true));
        assertEquals(joinOldOverload("MODERATOR"), url);
        assertFalse(url.contains("data-test"));
        assertTrue(url.contains("userdata-bbb_custom_style=" + BbbMeetingManager.bbbThemeStyle("#1A73E8") + "&"));
    }

    @Test
    @DisplayName("resolveStored reads the class's stored JSON; broken or missing JSON = no class values")
    void resolveStoredFromJson() {
        assertFalse(BbbHostView.resolveStored("{\"host_show_participant_list\":false}", null).showParticipantList());
        assertEquals(BbbHostView.ALL_VISIBLE, BbbHostView.resolveStored("{broken", null));
        assertEquals(BbbHostView.ALL_VISIBLE, BbbHostView.resolveStored(null, null));
        assertFalse(BbbHostView.resolveStored(null,
                settingJson("{\"defaultBbbHostShowParticipantCount\":false}")).showParticipantCount());
    }

    @Test
    @DisplayName("hidesAnything only when names or count are hidden")
    void hidesAnything() {
        assertFalse(BbbHostView.ALL_VISIBLE.hidesAnything());
        assertTrue(new BbbHostView(false, true).hidesAnything());
        assertTrue(new BbbHostView(true, false).hidesAnything());
    }

    @Test
    @DisplayName("keepStoredChoice: request values replaced by the stored ones (unset when none)")
    void keepStoredChoice() {
        vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO.BbbConfigDTO cfg =
                new vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO.BbbConfigDTO();
        cfg.setHostShowParticipantList(true);
        cfg.setHostShowParticipantCount(true);
        cfg.setDisableCam(true);
        BbbHostView.keepStoredChoice(cfg,
                "{\"host_show_participant_list\":false,\"host_show_participant_count\":true}");
        assertEquals(Boolean.FALSE, cfg.getHostShowParticipantList());
        assertEquals(Boolean.TRUE, cfg.getHostShowParticipantCount());
        assertEquals(Boolean.TRUE, cfg.getDisableCam());

        BbbHostView.keepStoredChoice(cfg, "{\"record\":true}");
        assertEquals(null, cfg.getHostShowParticipantList());
        assertEquals(null, cfg.getHostShowParticipantCount());

        cfg.setHostShowParticipantList(true);
        BbbHostView.keepStoredChoice(cfg, "{\"host_show_participant_list\":\"true\"}");
        assertEquals(null, cfg.getHostShowParticipantList());
    }

    @Test
    @DisplayName("shared room: hidden if either class hides, institute setting if either follows it, shown only if both show")
    void stricterOfTwoClasses() {
        Map<String, Object> hide = Map.of(BbbHostView.CLASS_LIST, false);
        Map<String, Object> show = Map.of(BbbHostView.CLASS_LIST, true);
        Map<String, Object> none = Map.of();
        assertEquals(Boolean.FALSE, BbbHostView.stricterOf(hide, show).get(BbbHostView.CLASS_LIST));
        assertEquals(Boolean.FALSE, BbbHostView.stricterOf(show, hide).get(BbbHostView.CLASS_LIST));
        assertEquals(Boolean.FALSE, BbbHostView.stricterOf(none, hide).get(BbbHostView.CLASS_LIST));
        assertEquals(Boolean.TRUE, BbbHostView.stricterOf(show, show).get(BbbHostView.CLASS_LIST));
        assertEquals(null, BbbHostView.stricterOf(show, none).get(BbbHostView.CLASS_LIST));
        assertEquals(null, BbbHostView.stricterOf(null, null).get(BbbHostView.CLASS_COUNT));

        // "follow the setting" on one side: the institute's hide wins over the other class's show.
        String instituteHides = settingJson("{\"defaultBbbHostShowParticipantList\":false}");
        assertFalse(BbbHostView.resolve(BbbHostView.stricterOf(show, none), instituteHides, MAPPER)
                .showParticipantList());
        // Nothing set anywhere: everything visible, as before.
        assertEquals(BbbHostView.ALL_VISIBLE, BbbHostView.resolve(BbbHostView.stricterOf(none, none), null, MAPPER));
    }
}
