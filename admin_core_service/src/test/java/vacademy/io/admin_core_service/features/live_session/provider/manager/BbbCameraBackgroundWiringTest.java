package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.provider.entity.BbbServerPool;
import vacademy.io.admin_core_service.features.live_session.provider.repository.LiveSessionProviderConfigRepository;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbActivenessTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.meeting.dto.CreateMeetingRequestDTO;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An institute with a camera background gets the settings file and the plugin on its classes;
 * everyone else's create call and join URLs are exactly what they were.
 */
class BbbCameraBackgroundWiringTest {

    private static final String CONFIG_URL = "https://api.example.com/admin-core-service/live-sessions/provider/meeting/bbb-client-settings?instituteId=inst-1";
    private static final BbbCameraBackgroundService.Config CONFIG =
            new BbbCameraBackgroundService.Config("https://cdn.example.com/a/1/", 1);

    private BbbMeetingManager manager(boolean hasBackground, List<URI> calls) throws Exception {
        WebClient.Builder web = WebClient.builder().exchangeFunction(request -> {
            calls.add(request.url());
            return Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type", "text/xml")
                    .body("<response><returncode>SUCCESS</returncode><meetingID>m</meetingID>"
                            + "<internalMeetingID>i</internalMeetingID></response>").build());
        });
        BbbServerRouter router = mock(BbbServerRouter.class);
        BbbServerPool pool = BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build();
        when(router.pickServer()).thenReturn(pool);
        when(router.getServer("srv-1")).thenReturn(pool);
        InstituteRepository institutes = mock(InstituteRepository.class);
        Institute institute = new Institute();
        institute.setId("inst-1");
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
        BbbCameraBackgroundService camera = mock(BbbCameraBackgroundService.class);
        when(camera.activeConfig("inst-1")).thenReturn(hasBackground ? Optional.of(CONFIG) : Optional.empty());
        when(camera.activeConfig(institute)).thenReturn(hasBackground ? Optional.of(CONFIG) : Optional.empty());
        BbbMeetingManager manager = new BbbMeetingManager(new ObjectMapper(),
                mock(LiveSessionProviderConfigRepository.class), web, institutes, mock(MediaService.class), router,
                mock(BbbActivenessTokenService.class),
                new BbbMediaUploadTokenService("secret", "off", Clock.systemUTC()), camera);
        set(manager, "bbbCallbackBaseUrl", "https://api.example.com");
        set(manager, "pipPluginEnabled", true);
        set(manager, "cameraBackgroundEnabled", true);
        return manager;
    }

    private static void set(Object target, String field, Object value) throws Exception {
        var f = BbbMeetingManager.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private Map<String, String> create(boolean hasBackground) throws Exception {
        List<URI> calls = new ArrayList<>();
        manager(hasBackground, calls).createMeeting(
                CreateMeetingRequestDTO.builder().topic("Class").durationMinutes(60).build(), "inst-1");
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : calls.get(0).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            params.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        params.remove("meetingID");
        params.remove("checksum");
        return params;
    }

    @Test
    @DisplayName("with a background: settings file and plugin are added, nothing else changes")
    void createWithBackground() throws Exception {
        Map<String, String> off = create(false);
        Map<String, String> on = create(true);

        assertEquals(CONFIG_URL, on.get("clientSettingsOverrideJsonUrl"));
        assertTrue(on.get("pluginManifests").contains("/plugins/vacademy-camera-background/manifest.json"));
        assertTrue(on.get("pluginManifests").contains("/plugins/picture-in-picture/manifest.json"));
        assertFalse(off.containsKey("clientSettingsOverrideJsonUrl"));
        assertFalse(off.get("pluginManifests").contains("camera-background"));
        on.remove("clientSettingsOverrideJsonUrl");
        on.remove("pluginManifests");
        off.remove("pluginManifests");
        assertEquals(off, on);
    }

    @Test
    @DisplayName("join URLs carry the flag only when the institute has a background")
    void joinFlag() throws Exception {
        String with = manager(true, new ArrayList<>()).buildJoinUrlForUser("meet-1", "Riya", "u1", "VIEWER", "inst-1", "srv-1");
        String teacher = manager(true, new ArrayList<>()).buildJoinUrlForUser("meet-1", "Sir", "u2", "MODERATOR", "inst-1", "srv-1");
        String without = manager(false, new ArrayList<>()).buildJoinUrlForUser("meet-1", "Riya", "u1", "VIEWER", "inst-1", "srv-1");

        assertTrue(with.contains("userdata-vacademy_camera_bg=1"));
        assertTrue(teacher.contains("userdata-vacademy_camera_bg=1"));
        assertFalse(without.contains("vacademy_camera_bg"));
    }

    @Test
    @DisplayName("a session with camera_background=false: no settings file, no plugin, no join flag")
    void sessionOptOut() throws Exception {
        List<URI> calls = new ArrayList<>();
        manager(true, calls).createMeeting(CreateMeetingRequestDTO.builder().topic("Dance").durationMinutes(60)
                .providerConfig(Map.of("camera_background", false)).build(), "inst-1");
        String query = URLDecoder.decode(calls.get(0).getRawQuery(), StandardCharsets.UTF_8);
        assertFalse(query.contains("clientSettingsOverrideJsonUrl"));
        assertFalse(query.contains("camera-background"));

        String joined = manager(true, new ArrayList<>()).buildJoinUrlForUser("meet-1", "Riya", "u1", "VIEWER",
                "inst-1", "srv-1", null, null, false, null, false);
        assertFalse(joined.contains("vacademy_camera_bg"));
    }

    @Test
    @DisplayName("camera_background missing, null or true keeps the background on; only false turns it off")
    void optOutOnlyOnExplicitFalse() {
        java.util.HashMap<String, Object> withNull = new java.util.HashMap<>();
        withNull.put("camera_background", null);
        assertTrue(BbbMeetingManager.cameraBackgroundNotOptedOut(Map.of()));
        assertTrue(BbbMeetingManager.cameraBackgroundNotOptedOut(withNull));
        assertTrue(BbbMeetingManager.cameraBackgroundNotOptedOut(Map.of("camera_background", true)));
        assertFalse(BbbMeetingManager.cameraBackgroundNotOptedOut(Map.of("camera_background", false)));
        assertFalse(BbbMeetingManager.cameraBackgroundNotOptedOut(Map.of("camera_background", "false")));
    }

    @Test
    @DisplayName("a stored null camera_background still creates the class with the background")
    void createWithNullSwitch() throws Exception {
        java.util.HashMap<String, Object> cfg = new java.util.HashMap<>();
        cfg.put("camera_background", null);
        List<URI> calls = new ArrayList<>();
        manager(true, calls).createMeeting(CreateMeetingRequestDTO.builder().topic("Class").durationMinutes(60)
                .providerConfig(cfg).build(), "inst-1");
        String query = URLDecoder.decode(calls.get(0).getRawQuery(), StandardCharsets.UTF_8);
        assertTrue(query.contains("clientSettingsOverrideJsonUrl"));
        assertTrue(query.contains("camera-background"));
    }
}
