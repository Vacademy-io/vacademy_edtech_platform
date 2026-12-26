package vacademy.io.admin_core_service.features.institute.service.setting;

import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

/** A certificate still renders when the template links resources that are skipped. */
class CertificatePdfResourceTest {

    private static final String ONE_PIXEL_PNG = "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";

    @Test
    void rendersWithInlineImageAndSkipsLocalResources() throws Exception {
        InstituteSettingService service = mock(InstituteSettingService.class, CALLS_REAL_METHODS);
        String name = InstituteSettingService.escapeHtmlText("<b>Anaya</b> & Co");
        String html = "<!DOCTYPE html><html><head>"
                + "<link rel=\"stylesheet\" href=\"file:///etc/hosts\"/>"
                + "<style>body{background:url('http://127.0.0.1:1/bg.png')}</style>"
                + "</head><body>"
                + "<img src=\"" + ONE_PIXEL_PNG + "\" style=\"width:10mm;height:10mm\"/>"
                + "<img src=\"http://169.254.169.254/latest/meta-data/\"/>"
                + "<img src=\"local/relative.png\"/>"
                + "<p>" + name + "</p></body></html>";

        long started = System.currentTimeMillis();
        MultipartFile pdf = service.convertHtmlToPdf(html, "probe", null);
        long took = System.currentTimeMillis() - started;

        byte[] bytes = pdf.getBytes();
        assertTrue(bytes.length > 500, "pdf produced");
        assertTrue(new String(bytes, 0, 5).startsWith("%PDF"), "pdf header");
        // Refused resources are skipped without a network wait.
        assertTrue(took < 5_000, "took " + took + " ms");
    }
}
