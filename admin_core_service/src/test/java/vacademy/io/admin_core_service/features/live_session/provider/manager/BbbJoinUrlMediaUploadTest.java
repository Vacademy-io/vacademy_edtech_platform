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

import java.time.Clock;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The upload token reaches only moderators of enabled institutes. */
class BbbJoinUrlMediaUploadTest {

    private static final String PARAM = "userdata-vacademy_media_upload=mu1.";

    private BbbMeetingManager manager;

    @BeforeEach
    void setUp() {
        BbbServerRouter router = mock(BbbServerRouter.class);
        when(router.getServer("srv-1")).thenReturn(BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build());
        manager = new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                mock(WebClient.Builder.class), mock(InstituteRepository.class), mock(MediaService.class),
                router, mock(BbbActivenessTokenService.class),
                new BbbMediaUploadTokenService("test-secret", "inst-1", Clock.systemUTC()), mock(BbbCameraBackgroundService.class));
    }

    private String join(String role, String instituteId) {
        return manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", role, instituteId, "srv-1");
    }

    @Test
    @DisplayName("moderator of an enabled institute gets the token")
    void moderatorGetsToken() {
        assertTrue(join("MODERATOR", "inst-1").contains(PARAM));
    }

    @Test
    @DisplayName("viewers and other institutes do not")
    void othersDoNot() {
        assertFalse(join("VIEWER", "inst-1").contains("vacademy_media_upload"));
        assertFalse(join("MODERATOR", "inst-2").contains("vacademy_media_upload"));
        assertFalse(join("MODERATOR", null).contains("vacademy_media_upload"));
    }
}
