package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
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
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The chosen starting layout reaches BBB's create call as {@code meetingLayout}. */
class BbbCreateMeetingLayoutTest {

    /** Runs createMeeting against a fake BBB and returns the create call's raw query. */
    private String createQuery(String instituteSetting, Map<String, Object> bbbConfig) throws Exception {
        return createQuery(instituteSetting, bbbConfig, true);
    }

    private String createQuery(String instituteSetting, Map<String, Object> bbbConfig, boolean aiClassPlugin) throws Exception {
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
        Institute institute = new Institute();
        institute.setSetting(instituteSetting);
        InstituteRepository institutes = mock(InstituteRepository.class);
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
        BbbMeetingManager manager = new BbbMeetingManager(new ObjectMapper(),
                mock(LiveSessionProviderConfigRepository.class), web, institutes,
                mock(MediaService.class), router, mock(BbbActivenessTokenService.class),
                new BbbMediaUploadTokenService("test-secret", "", Clock.systemUTC()),
                mock(BbbCameraBackgroundService.class));
        var callback = BbbMeetingManager.class.getDeclaredField("bbbCallbackBaseUrl");
        callback.setAccessible(true);
        callback.set(manager, "https://api.example.com");
        var plugin = BbbMeetingManager.class.getDeclaredField("aiClassPluginEnabled");
        plugin.setAccessible(true);
        plugin.set(manager, aiClassPlugin);

        manager.createMeeting(CreateMeetingRequestDTO.builder().topic("Class").durationMinutes(60)
                .bbbConfig(bbbConfig).build(), "inst-1");
        return calls.get(0).getRawQuery();
    }

    private static final String INSTITUTE_PRESENTATION =
            "{\"setting\":{\"LIVE_SESSION_SETTING\":{\"data\":{\"defaultBbbLayout\":\"PRESENTATION_FOCUS\"}}}}";

    @Test
    @DisplayName("nothing chosen: the create call carries no layout, as before")
    void untouched() throws Exception {
        assertFalse(createQuery(null, null).contains("meetingLayout"));
    }

    @Test
    @DisplayName("institute choice applies to a class without one; the class choice overrides it")
    void instituteThenClass() throws Exception {
        assertTrue(createQuery(INSTITUTE_PRESENTATION, null).contains("meetingLayout=PRESENTATION_FOCUS"));
        assertTrue(createQuery(INSTITUTE_PRESENTATION, Map.of("default_layout", "SMART_LAYOUT"))
                .contains("meetingLayout=SMART_LAYOUT"));
    }

    @Test
    @DisplayName("the AI teaches: she always gets a layout with room for her, whatever the class or the institute has")
    void roomForTheAiTeacher() throws Exception {
        assertTrue(createQuery(null, Map.of("ai_class", "AI")).contains("meetingLayout=CUSTOM_LAYOUT"));
        assertTrue(createQuery(INSTITUTE_PRESENTATION, Map.of("ai_class", "AI")).contains("meetingLayout=CUSTOM_LAYOUT"));
        assertTrue(createQuery(INSTITUTE_PRESENTATION, Map.of("ai_class", "AI", "default_layout", "SMART_LAYOUT"))
                .contains("meetingLayout=SMART_LAYOUT"));
    }

    @Test
    @DisplayName("a person teaches and she helps: her panel and her turns on the main part get the same room")
    void roomBesideATeacher() throws Exception {
        assertTrue(createQuery(null, Map.of("ai_class", "TEACHER")).contains("meetingLayout=CUSTOM_LAYOUT"));
        assertTrue(createQuery(INSTITUTE_PRESENTATION, Map.of("ai_class", "TEACHER")).contains("meetingLayout=CUSTOM_LAYOUT"));
        assertTrue(createQuery(INSTITUTE_PRESENTATION, Map.of("ai_class", "TEACHER", "default_layout", "SMART_LAYOUT"))
                .contains("meetingLayout=SMART_LAYOUT"));
    }

    @Test
    @DisplayName("no AI teacher, or she is switched off for everyone: the layout is as in any meeting")
    void otherClassesKeepTheirs() throws Exception {
        assertFalse(createQuery(null, Map.of("ai_class", "OFF")).contains("meetingLayout"));
        assertTrue(createQuery(INSTITUTE_PRESENTATION, Map.of("ai_class", "OFF")).contains("meetingLayout=PRESENTATION_FOCUS"));
        assertFalse(createQuery(null, Map.of("ai_class", "AI"), false).contains("meetingLayout"));
        assertFalse(createQuery(null, Map.of("ai_class", "TEACHER"), false).contains("meetingLayout"));
    }

    @Test
    @DisplayName("the class form's value survives the typed config DTO under default_layout")
    void dtoKeepsTheKey() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var dto = mapper.readValue("{\"default_layout\":\"VIDEO_FOCUS\"}", LiveSessionStep1RequestDTO.BbbConfigDTO.class);
        assertTrue(mapper.writeValueAsString(dto).contains("\"default_layout\":\"VIDEO_FOCUS\""));
    }
}
