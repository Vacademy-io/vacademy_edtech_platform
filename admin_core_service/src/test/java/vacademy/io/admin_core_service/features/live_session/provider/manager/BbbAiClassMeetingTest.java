package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.JsonNode;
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
import vacademy.io.common.meeting.dto.CreateMeetingRequestDTO;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A class with the AI teacher in it: one more plugin at create, her link at join, and learners who only listen when she teaches. */
class BbbAiClassMeetingTest {

    private static final String AI = "https://bbb.example.com/plugins/vacademy-ai-class/manifest.json";

    private Map<String, String> createParams(boolean enabled, Map<String, Object> bbbConfig) throws Exception {
        List<URI> calls = new ArrayList<>();
        WebClient.Builder web = WebClient.builder().exchangeFunction(request -> {
            calls.add(request.url());
            return Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type", "text/xml")
                    .body("<response><returncode>SUCCESS</returncode><meetingID>m</meetingID>"
                            + "<internalMeetingID>i</internalMeetingID></response>")
                    .build());
        });
        BbbServerRouter router = mock(BbbServerRouter.class);
        when(router.pickServer()).thenReturn(BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build());
        BbbMeetingManager manager = new BbbMeetingManager(new ObjectMapper(),
                mock(LiveSessionProviderConfigRepository.class), web, mock(InstituteRepository.class),
                mock(MediaService.class), router, mock(BbbActivenessTokenService.class),
                new BbbMediaUploadTokenService("test-secret", "", Clock.systemUTC()), mock(BbbCameraBackgroundService.class));
        set(manager, "bbbCallbackBaseUrl", "https://api.example.com");
        set(manager, "aiClassPluginEnabled", enabled);

        manager.createMeeting(CreateMeetingRequestDTO.builder().topic("Class").durationMinutes(60).bbbConfig(bbbConfig).build(), "inst-1");

        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : calls.get(0).getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            params.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        params.remove("meetingID");
        params.remove("checksum");
        return params;
    }

    private static void set(Object target, String field, Object value) throws Exception {
        var f = BbbMeetingManager.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static List<String> manifests(Map<String, String> params) throws Exception {
        List<String> urls = new ArrayList<>();
        for (JsonNode node : new ObjectMapper().readTree(params.get("pluginManifests"))) {
            urls.add(node.get("url").asText());
        }
        return urls;
    }

    @Test
    @DisplayName("a person teaches: one more plugin, a layout with room for her panel, and nothing else changes")
    void teacherLeads() throws Exception {
        Map<String, String> without = createParams(true, Map.of());
        Map<String, String> with = createParams(true, Map.of("ai_class", "TEACHER"));
        assertEquals(List.of(AI), manifests(with));
        assertEquals("false", with.get("lockSettingsHideUserList"));
        assertTrue(!without.containsKey("meetingLayout"));
        assertEquals("CUSTOM_LAYOUT", with.remove("meetingLayout"));
        // A choice that leaves her panel half its height gives way, one that suits is kept.
        assertEquals("CUSTOM_LAYOUT", createParams(true, Map.of("ai_class", "TEACHER", "default_layout", "VIDEO_FOCUS")).get("meetingLayout"));
        assertEquals("SMART_LAYOUT", createParams(true, Map.of("ai_class", "TEACHER", "default_layout", "SMART_LAYOUT")).get("meetingLayout"));
        with.remove("pluginManifests");
        assertEquals(without, with);
        assertTrue(!without.containsKey("pluginManifests"));
    }

    @Test
    @DisplayName("the AI teaches: learners' cameras go to the host only and their microphones are locked")
    void aiLeads() throws Exception {
        Map<String, String> with = createParams(true, Map.of("ai_class", "AI", "webcams_only_for_moderator", false,
                "disable_mic", false));
        assertEquals(List.of(AI), manifests(with));
        assertEquals("true", with.get("webcamsOnlyForModerator"));
        assertEquals("true", with.get("lockSettingsDisableMic"));
        // As in her classes on our own screen: no list of who else is there, and no chat between learners.
        for (String locked : List.of("lockSettingsHideUserList", "lockSettingsDisablePrivateChat", "lockSettingsDisablePublicChat")) {
            assertEquals("true", with.get(locked), locked);
        }
        assertEquals("false", with.get("lockSettingsDisableCam"));
    }

    @Test
    @DisplayName("switched off for everyone: the class is an ordinary meeting")
    void killSwitch() throws Exception {
        assertEquals(createParams(false, Map.of()), createParams(false, Map.of("ai_class", "AI")));
    }
}
