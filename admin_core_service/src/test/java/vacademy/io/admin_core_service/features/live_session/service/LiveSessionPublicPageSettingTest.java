package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LiveSessionPublicPageSettingTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private Map<String, Object> parse(String json) throws Exception {
        return LiveSessionPublicPageSetting.from(mapper.readValue(json, Map.class), mapper);
    }

    @Test
    void absentSettingOrKeyGivesNull() throws Exception {
        assertNull(LiveSessionPublicPageSetting.from(null, mapper));
        assertNull(parse("{}"));
        assertNull(parse("{\"other\":1}"));
    }

    @Test
    void defaultMissingOrUnknownModeGivesNull() throws Exception {
        assertNull(parse("{\"publicPage\":{\"mode\":\"default\"}}"));
        assertNull(parse("{\"publicPage\":{\"templateId\":\"x\"}}"));
        assertNull(parse("{\"publicPage\":{\"mode\":\"flash\"}}"));
        assertNull(parse("{\"publicPage\":{\"mode\":3}}"));
        assertNull(parse("{\"publicPage\":\"builtin\"}"));
    }

    @Test
    void builtinKeepsTemplateId() throws Exception {
        Map<String, Object> page = parse("{\"publicPage\":{\"mode\":\"builtin\",\"templateId\":\" bento-grid \"}}");
        assertEquals("builtin", page.get("mode"));
        assertEquals("bento-grid", page.get("templateId"));
        assertFalse(page.containsKey("customHtml"));
    }

    @Test
    void customKeepsHtmlAndCss() throws Exception {
        Map<String, Object> page = parse(
                "{\"publicPage\":{\"mode\":\"custom\",\"customHtml\":\"<p>x</p>\",\"customCss\":\"p{}\"}}");
        assertEquals("custom", page.get("mode"));
        assertEquals("<p>x</p>", page.get("customHtml"));
        assertEquals("p{}", page.get("customCss"));
    }

    @Test
    void siteKeepsTagAndRoute() throws Exception {
        Map<String, Object> page = parse(
                "{\"publicPage\":{\"mode\":\"site\",\"siteTag\":\"main\",\"pageRoute\":\"live\"}}");
        assertEquals("main", page.get("siteTag"));
        assertEquals("live", page.get("pageRoute"));
    }

    @Test
    void labelsKeepOnlyNonBlankStrings() throws Exception {
        Map<String, Object> page = parse(
                "{\"publicPage\":{\"mode\":\"builtin\",\"labels\":{\"a\":\"Join\",\"b\":4,\"c\":\"\",\"d\":null,\"e\":{\"x\":1}}}}");
        assertEquals(Map.of("a", "Join"), page.get("labels"));
        assertNull(parse("{\"publicPage\":{\"mode\":\"builtin\",\"labels\":{\"b\":4}}}").get("labels"));
    }

    @Test
    void unknownKeysAndOversizedBlobsAreCut() throws Exception {
        String html = "h".repeat(LiveSessionPublicPageSetting.MAX_HTML + 50);
        String css = "c".repeat(LiveSessionPublicPageSetting.MAX_CSS + 50);
        Map<String, Object> page = LiveSessionPublicPageSetting.from(
                Map.of("publicPage", Map.of("mode", "custom", "customHtml", html, "customCss", css, "secret", "no")),
                mapper);
        assertEquals(LiveSessionPublicPageSetting.MAX_HTML, ((String) page.get("customHtml")).length());
        assertEquals(LiveSessionPublicPageSetting.MAX_CSS, ((String) page.get("customCss")).length());
        assertFalse(page.containsKey("secret"));
    }

    @Test
    void jsonStringAndMalformedJson() {
        Map<String, Object> page = LiveSessionPublicPageSetting.from(
                "{\"publicPage\":{\"mode\":\"builtin\",\"templateId\":\"editorial\"}}", mapper);
        assertEquals("editorial", page.get("templateId"));
        assertNull(LiveSessionPublicPageSetting.from("{not json", mapper));
        assertNull(LiveSessionPublicPageSetting.from(12, mapper));
    }
}
