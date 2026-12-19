package vacademy.io.admin_core_service.features.institute.service.setting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Learner and course text substituted into certificate HTML prints as written. */
class CertificateTextEscapeTest {

    @Test
    void markupCharactersAreEscaped() {
        assertEquals("&lt;img src=x&gt; &quot;Q&quot; &#39;s",
                InstituteSettingService.escapeHtmlText("<img src=x> \"Q\" 's"));
    }

    @Test
    void plainNamesAreUnchanged() {
        assertEquals("Anaya Sharma", InstituteSettingService.escapeHtmlText("Anaya Sharma"));
        assertEquals("José Müller अनाया", InstituteSettingService.escapeHtmlText("José Müller अनाया"));
        assertEquals("", InstituteSettingService.escapeHtmlText(null));
    }

    /** Same treatment sanitizeToXhtml already gives the page, so existing output does not change. */
    @Test
    void ampersandsMatchThePreviousRendering() {
        assertEquals("AT&amp;T", InstituteSettingService.escapeHtmlText("AT&T"));
        assertEquals("AT&amp;T", InstituteSettingService.escapeHtmlText("AT&amp;T"));
        assertEquals("&#169; 2026", InstituteSettingService.escapeHtmlText("&#169; 2026"));
    }

    @Test
    void escapedNameStaysTextInTheRenderedXhtml() {
        String name = InstituteSettingService.escapeHtmlText("<span style=\"color:red\">Evil</span>");
        String xhtml = InstituteSettingService.sanitizeToXhtml("<html><body><p>" + name + "</p></body></html>");
        assertFalse(xhtml.contains("<span"), xhtml);
        assertTrue(xhtml.contains("&lt;span"), xhtml);
    }

    @Test
    void imageAndColourTokensAreLeftForAttributes() {
        assertTrue(InstituteSettingService.NON_TEXT_CERTIFICATE_TOKENS.contains("{{INSTITUTE_LOGO}}"));
        assertTrue(InstituteSettingService.NON_TEXT_CERTIFICATE_TOKENS.contains("{{CERTIFICATE_QR}}"));
        assertFalse(InstituteSettingService.NON_TEXT_CERTIFICATE_TOKENS.contains("{{STUDENT_NAME}}"));
    }
}
