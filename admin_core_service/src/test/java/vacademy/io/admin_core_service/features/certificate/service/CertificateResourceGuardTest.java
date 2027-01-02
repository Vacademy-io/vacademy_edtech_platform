package vacademy.io.admin_core_service.features.certificate.service;

import com.openhtmltopdf.extend.FSUriResolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which resources a certificate template may load. Literal IPs only, so no DNS is needed. */
class CertificateResourceGuardTest {

    private static final String PUBLIC_IMAGE = "https://93.184.216.34/logo.png";

    @Test
    void publicHttpAndHttpsImagesAreAllowed() {
        assertNull(CertificateResourceGuard.refusalReason(PUBLIC_IMAGE));
        assertNull(CertificateResourceGuard.refusalReason("http://93.184.216.34/a b.png"));
    }

    @Test
    void nonPublicAddressesAndOtherSchemesAreRefused() {
        String[] refused = {
                "http://127.0.0.1/x.png",
                "http://10.1.2.3/x.png",
                "http://172.16.0.5/x.png",
                "http://192.168.1.1/x.png",
                "http://169.254.169.254/latest/meta-data/",
                "http://100.64.0.1/x.png",
                "http://[::1]/x.png",
                "http://[fd00::1]/x.png",
                "http://localhost/x.png",
                "http://some-service.default.svc.cluster.local/x.png",
                "http://admin-core-service/x.png",
                "file:///etc/hosts",
                "ftp://93.184.216.34/x.png",
                "http://user:pw@93.184.216.34/x.png",
                "",
        };
        for (String url : refused) {
            assertNotNull(CertificateResourceGuard.refusalReason(url), url);
        }
    }

    @Test
    void rendererResolverKeepsDataUrisAndPublicUrlsOnly() {
        FSUriResolver resolver = CertificateResourceGuard.uriResolver();
        String data = "data:image/png;base64,iVBORw0KGgo=";
        assertEquals(data, resolver.resolveURI("file:///", data));
        assertEquals(PUBLIC_IMAGE, resolver.resolveURI("file:///", PUBLIC_IMAGE));
        assertNull(resolver.resolveURI("file:///", "http://127.0.0.1/x.png"));
        assertNull(resolver.resolveURI("file:///", "images/relative.png"));
        assertNull(resolver.resolveURI("file:///", "file:///etc/hosts"));
    }

    @Test
    void refusedUrlIsNeverFetched() {
        assertNull(CertificateResourceGuard.fetch("http://127.0.0.1:1/x.png"));
        assertNull(CertificateResourceGuard.fetch("http://169.254.169.254/latest/meta-data/"));
    }

    @Test
    void logHostNeverCarriesPathOrQuery() {
        assertEquals("cdn.example.com", CertificateResourceGuard.hostOf("https://cdn.example.com/a/b.png?sig=abc"));
        assertEquals("file:", CertificateResourceGuard.hostOf("file:///etc/hosts"));
    }
}
