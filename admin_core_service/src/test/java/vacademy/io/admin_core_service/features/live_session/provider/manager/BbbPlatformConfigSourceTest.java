package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.provider.entity.BbbServerPool;
import vacademy.io.admin_core_service.features.live_session.provider.entity.LiveSessionProviderConfig;
import vacademy.io.admin_core_service.features.live_session.provider.repository.BbbServerPoolRepository;
import vacademy.io.admin_core_service.features.live_session.provider.repository.LiveSessionProviderConfigRepository;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbActivenessTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The BBB secret lives in the server pool. A platform-level config row that still holds an
 * older secret must not be used, or accepted, while the pool has a server.
 */
class BbbPlatformConfigSourceTest {

    private static final String PROVIDER = "BBB_MEETING";

    private BbbServerPoolRepository pool;
    private LiveSessionProviderConfigRepository configs;
    private BbbMeetingManager manager;

    @BeforeEach
    void setUp() {
        pool = mock(BbbServerPoolRepository.class);
        configs = mock(LiveSessionProviderConfigRepository.class);
        manager = new BbbMeetingManager(new ObjectMapper(), configs, mock(WebClient.Builder.class),
                mock(InstituteRepository.class), mock(MediaService.class), new BbbServerRouter(pool),
                mock(BbbActivenessTokenService.class), mock(BbbMediaUploadTokenService.class),
                mock(BbbCameraBackgroundService.class));
        when(configs.findByProviderAndStatusIn(eq(PROVIDER), any())).thenReturn(Optional.of(config("old-secret")));
    }

    private static LiveSessionProviderConfig config(String secret) {
        return LiveSessionProviderConfig.builder().provider(PROVIDER).status("ACTIVE")
                .configJson("{\"apiUrl\":\"https://row.example.com/api\",\"secret\":\"" + secret + "\"}").build();
    }

    private void poolHasServer() {
        when(pool.findByEnabledTrueOrderByPriorityAsc()).thenReturn(List.of(BbbServerPool.builder()
                .id("srv-1").apiUrl("https://pool.example.com/api").secret("new-secret").build()));
    }

    @Test
    @DisplayName("the primary pool server is the platform config, not the older row")
    void poolWins() {
        poolHasServer();
        assertEquals("new-secret", manager.getConfigMap(null).get("secret"));
        assertEquals("https://pool.example.com/api", manager.getConfigMap("inst-1").get("apiUrl"));
    }

    @Test
    @DisplayName("an institute with its own BBB config keeps it")
    void instituteConfigStillWins() {
        poolHasServer();
        when(configs.findByInstituteIdAndProviderAndStatusIn(eq("inst-1"), eq(PROVIDER), any()))
                .thenReturn(Optional.of(config("own-secret")));
        assertEquals("own-secret", manager.getConfigMap("inst-1").get("secret"));
    }

    @Test
    @DisplayName("no pool server: the platform row is used as before")
    void rowUsedWhenPoolEmpty() {
        assertEquals("old-secret", manager.getConfigMap(null).get("secret"));
        assertTrue(manager.validateBbbSecret("old-secret"));
    }

    @Test
    @DisplayName("a recording callback with the older secret is refused while the pool has a server")
    void olderSecretNotAccepted() {
        poolHasServer();
        assertTrue(manager.validateBbbSecret("new-secret"));
        assertFalse(manager.validateBbbSecret("old-secret"));
    }
}
