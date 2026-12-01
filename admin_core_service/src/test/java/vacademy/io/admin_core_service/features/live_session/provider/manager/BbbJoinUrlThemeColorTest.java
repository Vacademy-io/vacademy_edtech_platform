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
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.institute.entity.Institute;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The institute theme reaches BBB as userdata-bbb_custom_style. institute_theme_code is a preset
 * NAME ("primary" = the default orange) or a hex; only a real colour may reach the CSS, since
 * "--color-primary:primary" is invalid and turned BBB's primary buttons transparent.
 */
class BbbJoinUrlThemeColorTest {

    private InstituteRepository institutes;
    private BbbMeetingManager manager;

    @BeforeEach
    void setUp() {
        BbbServerRouter router = mock(BbbServerRouter.class);
        BbbServerPool server = BbbServerPool.builder()
                .apiUrl("https://bbb.example.com/bigbluebutton/api").secret("s3cret").build();
        when(router.getServer("srv-1")).thenReturn(server);
        when(router.isPrimary(server)).thenReturn(true);
        institutes = mock(InstituteRepository.class);
        manager = new BbbMeetingManager(new ObjectMapper(), mock(LiveSessionProviderConfigRepository.class),
                mock(WebClient.Builder.class), institutes, mock(MediaService.class),
                router, mock(BbbActivenessTokenService.class));
    }

    private String joinWithTheme(String themeCode) {
        Institute institute = new Institute();
        institute.setInstituteThemeCode(themeCode);
        when(institutes.findById(anyString())).thenReturn(Optional.of(institute));
        String url = manager.buildJoinUrlForUser("meet-1", "Riya", "user-1", "VIEWER", "inst-1", "srv-1",
                null, null, false);
        return URLDecoder.decode(url, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("preset code: BBB gets the preset's hex, never the code itself")
    void presetCodeResolvesToHex() {
        String url = joinWithTheme("primary");
        assertTrue(url.contains("--color-primary:#ED7424;"), url);
        assertTrue(url.contains("--btn-primary-bg:#ED7424;"), url);
        assertFalse(url.contains(":primary;"), url);
    }

    @Test
    @DisplayName("custom hex: passed through unchanged")
    void customHexPassesThrough() {
        assertTrue(joinWithTheme("#1B73E8").contains("--color-primary:#1B73E8;"));
    }

    @Test
    @DisplayName("unknown code: no custom style (BBB keeps its own blue), audio defaults still sent")
    void unknownCodeSkipsStyleOnly() {
        String url = joinWithTheme("not-a-theme");
        assertFalse(url.contains("bbb_custom_style"), url);
        assertTrue(url.contains("userdata-bbb_auto_join_audio=true"), url);
    }
}
