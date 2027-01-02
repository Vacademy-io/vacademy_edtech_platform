package vacademy.io.admin_core_service.features.live_session.provider.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class BbbPoolControllerAccessTest {

    private final BbbPoolController controller = new BbbPoolController(null, null);

    @Test
    void clusterCallWithoutForwardingHeadersIsAnswered() {
        assertDoesNotThrow(() -> controller.clusterCallersOnly(new MockHttpServletRequest("GET", "/x")));
    }

    @Test
    void callThroughTheIngressIsRefused() {
        MockHttpServletRequest forwarded = new MockHttpServletRequest("GET", "/x");
        forwarded.addHeader("X-Forwarded-For", "198.51.100.7");
        assertThrows(ResponseStatusException.class, () -> controller.clusterCallersOnly(forwarded));

        MockHttpServletRequest realIp = new MockHttpServletRequest("POST", "/x");
        realIp.addHeader("X-Real-IP", "198.51.100.7");
        assertThrows(ResponseStatusException.class, () -> controller.clusterCallersOnly(realIp));
    }

    @Test
    void publicAccessSwitchLetsIngressCallsThrough() {
        ReflectionTestUtils.setField(controller, "publicAccess", true);
        MockHttpServletRequest forwarded = new MockHttpServletRequest("GET", "/x");
        forwarded.addHeader("X-Forwarded-For", "198.51.100.7");
        assertDoesNotThrow(() -> controller.clusterCallersOnly(forwarded));
    }
}
