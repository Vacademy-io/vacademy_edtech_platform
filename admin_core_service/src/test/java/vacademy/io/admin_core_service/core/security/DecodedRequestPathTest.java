package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.ServletRequestPathUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecodedRequestPathTest {

    private static final String PLAIN = "/admin-core-service/v1/invoices/0b5c1f0e/download";

    private static String of(String uri) {
        return DecodedRequestPath.of(new MockHttpServletRequest("GET", uri));
    }

    @Test
    void aPlainPathIsReadAsItIs() {
        for (String uri : List.of(PLAIN, "/admin-core-service/health/ping", "/admin-core-service/v1/things/",
                "/admin-core-service//v1/things", "/Admin-Core-Service/V1/things", "/", "")) {
            assertEquals(uri, of(uri), uri);
        }
    }

    @Test
    void anEscapedCharacterIsReadAsThePlainOne() {
        for (String uri : List.of("/%61dmin-core-service/v1/invoices/0b5c1f0e/download",
                "/admin-core-service/v1/invoices/0b%35c1f0e/download",
                "/admin-core-service/v1/inv%6fices/0b5c1f0e/download",
                "/admin-core-service/v1/inv%6Fices/0b5c1f0e/download",
                "/%61%64min-core-service/%761/invoices/0b5c1f0e/downloa%64")) {
            assertEquals(PLAIN, of(uri), uri);
        }
    }

    @Test
    void aNameAndValuePartOfASegmentIsLeftOut() {
        assertEquals(PLAIN, of("/admin-core-service/v1;a=b/invoices/0b5c1f0e;c=d/download"));
    }

    @Test
    void anEscapeIsReadOnce() {
        assertEquals("/admin-core-service/v1/invoices/0b%35c1f0e/download",
                of("/admin-core-service/v1/invoices/0b%2535c1f0e/download"));
    }

    @Test
    void anEscapedSeparatorStartsNoNewSegment() {
        assertEquals("/admin-core-service/open/v1/certificate/verify/EDU%2F2026%2F001/document",
                of("/admin-core-service/open/v1/certificate/verify/EDU%2F2026%2f001/document"));
    }

    @Test
    void aPathThatCannotBeDecodedHasNoDecodedForm() {
        assertNull(of("/admin-core-service/v1/invoices/%zz/download"));
        assertNull(of("/admin-core-service/packages/v1/x%4"));
    }

    @Test
    void thePathTheHandlerMappingReadIsTheOneUsed() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-core-service/v1/th%69ngs");
        assertEquals("/admin-core-service/v1/things", DecodedRequestPath.of(request));
        // Reading it leaves nothing behind on a request no mapping has read yet.
        assertFalse(ServletRequestPathUtils.hasCachedPath(request));

        ServletRequestPathUtils.parseAndCache(request);
        assertEquals("/admin-core-service/v1/things", DecodedRequestPath.of(request));
        assertTrue(ServletRequestPathUtils.hasCachedPath(request));
    }
}
