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

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * How somebody comes into the meeting's audio. The settings only travel for an institute with a theme colour,
 * so this one has it: without it none of them would be in the link and nothing here would be tested.
 */
class BbbJoinUrlAudioTest {

    private static final String FORCED = "userdata-bbb_force_listen_only=true";
    private static final String STRAIGHT_TO_MIC = "userdata-bbb_listen_only_mode=false";

    private BbbMeetingManager manager;

    @BeforeEach
    void setUp() {
        BbbServerRouter router = mock(BbbServerRouter.class);
        when(router.getServer("srv-1")).thenReturn(BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build());
        Institute institute = new Institute();
        institute.setInstituteThemeCode("blue");
        InstituteRepository institutes = mock(InstituteRepository.class);
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
        manager = new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                mock(WebClient.Builder.class), institutes, mock(MediaService.class),
                router, mock(BbbActivenessTokenService.class),
                mock(BbbMediaUploadTokenService.class), mock(BbbCameraBackgroundService.class));
    }

    /** Which of the two settings the link carries: "forced", "microphone" or "" for neither. */
    private String audio(String role, boolean micOff, String aiMode) {
        String url = manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", role, "inst-1", "srv-1", micOff, null, false,
                null, false, null, aiMode == null ? Map.of() : Map.of("userdata-vacademy_ai_class_mode", aiMode));
        assertTrue(url.contains("userdata-bbb_auto_join_audio=true"), url);
        return (url.contains(FORCED) ? "forced" : "") + (url.contains(STRAIGHT_TO_MIC) ? "microphone" : "");
    }

    @Test
    @DisplayName("where the AI teacher gives the class, only the meeting's lock keeps learners quiet: a host can lift it and let them speak")
    void learnersOfTheAiTeacher() {
        assertEquals("", audio("VIEWER", false, "ai"));
        assertEquals("", audio("VIEWER", true, "ai"));
    }

    @Test
    @DisplayName("the host of such a class comes in with a microphone, as in any other")
    void hostOfTheAiTeacher() {
        assertEquals("microphone", audio("MODERATOR", false, "ai"));
        assertEquals("microphone", audio("MODERATOR", true, "ai"));
    }

    @Test
    @DisplayName("every other class is joined exactly as before, with the AI beside the teacher or without it")
    void everyOtherClass() {
        for (String mode : new String[] {null, "teacher"}) {
            for (String role : new String[] {"VIEWER", "MODERATOR"}) {
                assertEquals("microphone", audio(role, false, mode), role + " " + mode);
                assertEquals("forced", audio(role, true, mode), role + " " + mode);
            }
        }
    }
}
