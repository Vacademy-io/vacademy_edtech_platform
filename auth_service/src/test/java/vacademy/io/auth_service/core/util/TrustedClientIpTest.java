package vacademy.io.auth_service.core.util;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TrustedClientIpTest {

    private static HttpServletRequest request(String cf, String realIp, String forwarded, String socket) {
        HttpServletRequest http = mock(HttpServletRequest.class);
        when(http.getHeader("CF-Connecting-IP")).thenReturn(cf);
        when(http.getHeader("X-Real-IP")).thenReturn(realIp);
        when(http.getHeader("X-Forwarded-For")).thenReturn(forwarded);
        when(http.getRemoteAddr()).thenReturn(socket);
        return http;
    }

    @Test
    void aScriptCannotNameItsOwnAddress() {
        // Straight to our ingress: the CF header is whatever the client typed.
        assertEquals("152.56.10.20", TrustedClientIp.of(request("1.2.3.4", "152.56.10.20", "1.2.3.4", "10.42.0.1")));
        assertEquals("152.56.10.20", TrustedClientIp.of(request("1.2.3.4", null, "9.9.9.9, 152.56.10.20", "10.42.0.1")));
    }

    @Test
    void behindCloudflareTheVisitorIsTheOneCloudflareSaw() {
        assertEquals("106.219.5.6", TrustedClientIp.of(request("106.219.5.6", "162.158.1.2", null, "10.42.0.1")));
        assertEquals("2401:4900::1", TrustedClientIp.of(request("2401:4900::1", "2a06:98c1::5", null, null)));
    }

    @Test
    void aCloudflareConnectionWithoutTheHeaderCountsAsTheEdge() {
        assertEquals("162.158.1.2", TrustedClientIp.of(request(null, "162.158.1.2", null, null)));
    }

    @Test
    void fallsBackToTheSocket() {
        assertEquals("10.42.1.87", TrustedClientIp.of(request(null, null, null, "10.42.1.87")));
        assertEquals("10.42.1.87", TrustedClientIp.of(request("1.2.3.4", " ", "", "10.42.1.87")));
        assertNull(TrustedClientIp.of(request(null, null, null, null)));
    }

    @Test
    void onlyRealCloudflareRangesAreTrusted() {
        assertTrue(TrustedClientIp.isCloudflare("104.16.0.1"));
        assertTrue(TrustedClientIp.isCloudflare("172.71.255.255"));
        assertFalse(TrustedClientIp.isCloudflare("172.72.0.1"));
        assertFalse(TrustedClientIp.isCloudflare("198.51.100.10"));
        assertFalse(TrustedClientIp.isCloudflare("not-an-ip"));
        assertFalse(TrustedClientIp.isCloudflare("cafe.cloudflare.com"));
        assertFalse(TrustedClientIp.isCloudflare("2401:4900::1"));
    }
}
