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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * bbb_config.hide_whiteboard_on_join reaches the BBB client as
 * userdata-bbb_hide_presentation_on_join — and only when the class opted in, so
 * every existing class keeps opening with the whiteboard as before.
 */
class BbbJoinUrlHideWhiteboardTest {

    private static final String PARAM = "userdata-bbb_hide_presentation_on_join=true";

    private BbbMeetingManager manager;

    @BeforeEach
    void setUp() {
        BbbServerRouter router = mock(BbbServerRouter.class);
        when(router.getServer("srv-1")).thenReturn(BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build());
        manager = new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                mock(WebClient.Builder.class), mock(InstituteRepository.class), mock(MediaService.class),
                router, mock(BbbActivenessTokenService.class),
                mock(BbbMediaUploadTokenService.class), mock(BbbCameraBackgroundService.class));
    }

    private String join(boolean hideWhiteboard) {
        return manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "VIEWER", null, "srv-1",
                null, null, hideWhiteboard);
    }

    @Test
    @DisplayName("option on: join URL asks BBB to start with the whiteboard minimized")
    void optionOnAddsParam() {
        assertTrue(join(true).contains(PARAM));
    }

    @Test
    @DisplayName("option off: join URL unchanged")
    void optionOffLeavesUrlAlone() {
        assertFalse(join(false).contains("bbb_hide_presentation_on_join"));
    }

    @Test
    @DisplayName("where the AI teacher gives the class she is shown in that place, so it stays open; beside a teacher the option counts")
    void neverWhereTheAiTeaches() {
        for (String mode : new String[] {"ai", "teacher"}) {
            String url = manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "VIEWER", null, "srv-1", null, null, true,
                    null, true, null, java.util.Map.of("userdata-vacademy_ai_class_mode", mode));
            assertTrue(url.contains("userdata-vacademy_ai_class_mode=" + mode));
            org.junit.jupiter.api.Assertions.assertEquals("teacher".equals(mode), url.contains(PARAM), mode);
        }
    }

    private String joinAiClass(String role, String mode) {
        return manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", role, null, "srv-1", null, null, false,
                null, true, null, mode == null ? java.util.Map.of() : java.util.Map.of("userdata-vacademy_ai_class_mode", mode));
    }

    @Test
    @DisplayName("where the AI teaches the chat does not stand open beside her, nor a learner's list of people")
    void nothingOpenBesideTheAiTeacher() {
        String chat = "userdata-bbb_show_public_chat_on_login=false";
        String people = "userdata-bbb_show_participants_on_login=false";
        String learner = joinAiClass("VIEWER", "ai");
        assertTrue(learner.contains(chat));
        assertTrue(learner.contains(people));
        // Whoever runs the class needs to see who is there, and lets learners speak from that list.
        String host = joinAiClass("MODERATOR", "ai");
        assertTrue(host.contains(chat));
        assertFalse(host.contains(people));
        for (String mode : new String[] {"teacher", null}) {
            for (String role : new String[] {"VIEWER", "MODERATOR"}) {
                String url = joinAiClass(role, mode);
                assertFalse(url.contains("bbb_show_public_chat_on_login"), mode + role);
                assertFalse(url.contains("bbb_show_participants_on_login"), mode + role);
            }
        }
    }

    @Test
    @DisplayName("callers that predate the option never hide the whiteboard")
    void olderOverloadDefaultsToShown() {
        String url = manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "VIEWER", null, "srv-1",
                null, null);
        assertFalse(url.contains("bbb_hide_presentation_on_join"));
    }
}
