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

/**
 * Switching the media upload plugin on must add one plugin manifest to the create
 * call and change nothing else; switched off, the call is what it was before.
 */
class BbbCreateMeetingMediaUploadTest {

    private static final String PIP = "https://bbb.example.com/plugins/picture-in-picture/manifest.json";
    private static final String UPLOAD = "https://bbb.example.com/plugins/vacademy-media-upload/manifest.json";

    /** Runs createMeeting against a fake BBB and returns the create call's query parameters. */
    private Map<String, String> createParams(String enabledInstitutes, boolean pip) throws Exception {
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
                new BbbMediaUploadTokenService("test-secret", enabledInstitutes, Clock.systemUTC()), mock(BbbCameraBackgroundService.class));
        set(manager, "bbbCallbackBaseUrl", "https://api.example.com");
        set(manager, "pipPluginEnabled", pip);

        manager.createMeeting(CreateMeetingRequestDTO.builder().topic("Class").durationMinutes(60).build(), "inst-1");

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
    @DisplayName("off, or on for another institute: only the plugins loaded before")
    void offIsUnchanged() throws Exception {
        assertEquals(List.of(PIP), manifests(createParams("", true)));
        assertEquals(createParams("", true), createParams("inst-other", true));
        assertTrue(!createParams("", false).containsKey("pluginManifests"));
    }

    @Test
    @DisplayName("on: one extra manifest, every other create parameter identical")
    void onAddsOnlyTheManifest() throws Exception {
        Map<String, String> off = createParams("", true);
        Map<String, String> on = createParams("inst-1", true);

        assertEquals(List.of(PIP, UPLOAD), manifests(on));
        off.remove("pluginManifests");
        on.remove("pluginManifests");
        assertEquals(off, on);
        assertEquals(List.of(UPLOAD), manifests(createParams("*", false)));
    }
}
