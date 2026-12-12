package vacademy.io.admin_core_service.features.live_session.provider.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real property wiring: on for everyone unless the setting says otherwise. */
class BbbMediaUploadDefaultsTest {

    private BbbMediaUploadTokenService service(String instituteIds) {
        Map<String, Object> props = new HashMap<>();
        props.put("bbb.media-upload.token-secret", "test-secret");
        if (instituteIds != null) {
            props.put("bbb.plugins.media-upload.institute-ids", instituteIds);
        }
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", props));
            context.register(PropertySourcesPlaceholderConfigurer.class, BbbMediaUploadTokenService.class);
            context.refresh();
            return context.getBean(BbbMediaUploadTokenService.class);
        }
    }

    @Test
    @DisplayName("no setting: every institute gets it")
    void onByDefault() {
        BbbMediaUploadTokenService service = service(null);
        assertTrue(service.isEnabledFor("any-institute"));
        assertTrue(service.mintJoinToken("meet-1", "user-1") != null);
    }

    @Test
    @DisplayName("a list limits it; off and empty switch it off")
    void canBeLimitedOrSwitchedOff() {
        assertTrue(service("inst-1").isEnabledFor("inst-1"));
        assertFalse(service("inst-1").isEnabledFor("inst-2"));
        assertFalse(service("off").isEnabledFor("inst-1"));
        assertFalse(service("").isEnabledFor("inst-1"));
        assertFalse(service("").isConfigured());
    }
}
