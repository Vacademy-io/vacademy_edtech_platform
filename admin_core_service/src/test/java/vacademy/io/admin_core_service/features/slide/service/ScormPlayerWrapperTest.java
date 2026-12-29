package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The generated SCORM player page (ScormService.playerWrapperHtml). */
class ScormPlayerWrapperTest {

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            count++;
        }
        return count;
    }

    @Test
    void pageIsBuiltAroundTheLaunchPath() {
        String html = ScormService.playerWrapperHtml("res/index.html");
        assertTrue(html.contains("data-src=\"res/index.html\""));
        assertTrue(html.contains("height: 100%;"), "%% in the template must come out as a single %");
    }

    @Test
    void bothApisReadThroughTheCountAwareLookup() {
        String html = ScormService.playerWrapperHtml("index_lms.html");
        // LMSGetValue (SCORM 1.2) and GetValue (SCORM 2004)
        assertEquals(2, occurrences(html, "var value = readValue(key);"));
        // the plain lookup only survives inside readValue
        assertEquals(1, occurrences(html, "cmiData[key] || ''"));
        assertTrue(html.contains("key.slice(-7) === '._count'"));
    }
}
