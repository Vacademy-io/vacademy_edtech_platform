package vacademy.io.admin_core_service.features.commerce.label.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.commerce.label.enums.LabelTemplate;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The print settings: today's look by default, broken stored values read safe, bad input refused. */
class CommercePrintSettingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    @Test
    void theDefaultsAreWhatPrintsToday() {
        CommercePrintSettings.Settings d = CommercePrintSettings.defaults();
        assertEquals(LabelTemplate.STICKER_50X25, d.labels().defaultTemplate());
        assertEquals("both", d.labels().defaultLanguage());
        assertTrue(d.labels().showQr() && d.labels().showSku() && d.labels().showVariant() && d.labels().showPrice());
        assertEquals(80, d.receipt().widthMm());
        assertNull(d.receipt().footerHi());
        assertNull(d.receipt().footerEn());
        // Today's bill carries no logo, so a shop that never saves keeps printing none.
        assertFalse(d.receipt().showLogo());
        assertEquals(d, CommercePrintSettings.parse(null));
        assertEquals(d, CommercePrintSettings.parse(JSON.createObjectNode()));
    }

    @Test
    void brokenStoredValuesReadAsTheirDefaultOneByOne() throws Exception {
        CommercePrintSettings.Settings s = CommercePrintSettings.parse(json("""
                {"labels": {"defaultTemplate": "ROLL_99", "defaultLanguage": "fr", "showQr": "no",
                            "showSku": false, "showVariant": 1, "showPrice": null},
                 "receipt": {"widthMm": 58, "footer": {"hi": 7, "en": "  Thank you  "}, "showLogo": "yes"}}
                """));
        assertEquals(LabelTemplate.STICKER_50X25, s.labels().defaultTemplate());
        assertEquals("both", s.labels().defaultLanguage());
        assertTrue(s.labels().showQr());
        assertFalse(s.labels().showSku(), "a readable value is kept");
        assertTrue(s.labels().showVariant());
        assertTrue(s.labels().showPrice());
        assertEquals(80, s.receipt().widthMm(), "58 mm is not offered, so it reads as 80");
        assertNull(s.receipt().footerHi());
        assertEquals("Thank you", s.receipt().footerEn());
        assertFalse(s.receipt().showLogo());

        assertEquals(CommercePrintSettings.defaults(), CommercePrintSettings.parse(json("[1, 2]")));
        assertEquals(CommercePrintSettings.defaults(), CommercePrintSettings.parse(json("{\"labels\": 3, \"receipt\": \"x\"}")));
        String longFooter = "a".repeat(201);
        assertNull(CommercePrintSettings.parse(json("{\"receipt\": {\"footer\": {\"en\": \"" + longFooter + "\"}}}"))
                .receipt().footerEn());
    }

    @Test
    void aBodyChangesOnlyTheKeysItSends() throws Exception {
        CommercePrintSettings.Settings next = CommercePrintSettings.fromBody(json("""
                {"labels": {"default_template": "A4_65", "show_sku": false},
                 "receipt": {"footer": {"hi": " धन्यवाद "}}}
                """), CommercePrintSettings.defaults());
        assertEquals(LabelTemplate.A4_65, next.labels().defaultTemplate());
        assertEquals("both", next.labels().defaultLanguage());
        assertFalse(next.labels().showSku());
        assertTrue(next.labels().showQr());
        assertEquals("धन्यवाद", next.receipt().footerHi());
        assertNull(next.receipt().footerEn());

        CommercePrintSettings.Settings cleared = CommercePrintSettings.fromBody(
                json("{\"receipt\": {\"footer\": {\"hi\": \"   \"}}}"), next);
        assertNull(cleared.receipt().footerHi(), "blank clears");
        assertNull(CommercePrintSettings.fromBody(json("{\"receipt\": {\"footer\": null}}"), next).receipt().footerHi());
        assertEquals(next, CommercePrintSettings.fromBody(json("{}"), next));
        assertEquals(next, CommercePrintSettings.fromBody(json("{\"version\": \"abc\"}"), next));
    }

    @Test
    void notAllowedValuesAre400() throws Exception {
        String footer200 = "a".repeat(200);
        CommercePrintSettings.fromBody(json("{\"receipt\": {\"footer\": {\"en\": \"" + footer200 + "\"}}}"),
                CommercePrintSettings.defaults());
        for (String body : new String[]{
                "{\"receipt\": {\"width_mm\": 58}}",
                "{\"receipt\": {\"width_mm\": \"80\"}}",
                "{\"receipt\": {\"footer\": {\"en\": \"" + "a".repeat(201) + "\"}}}",
                "{\"receipt\": {\"footer\": {\"fr\": \"merci\"}}}",
                "{\"receipt\": {\"footer\": {\"en\": 5}}}",
                "{\"receipt\": {\"footer\": \"thanks\"}}",
                "{\"receipt\": {\"show_logo\": \"yes\"}}",
                "{\"receipt\": {\"paper\": 80}}",
                "{\"labels\": {\"default_template\": \"ROLL\"}}",
                "{\"labels\": {\"default_template\": 1}}",
                "{\"labels\": {\"default_language\": \"fr\"}}",
                "{\"labels\": {\"show_qr\": null}}",
                "{\"labels\": {\"show_name\": false}}",
                "{\"labels\": {\"show_mrp\": false}}",
                "{\"labels\": []}",
                "{\"printing\": {}}",
                "[]"}) {
            assertThrows(InvalidRequestException.class,
                    () -> CommercePrintSettings.fromBody(json(body), CommercePrintSettings.defaults()), body);
        }
    }

    @Test
    void storedAndViewRoundTrip() throws Exception {
        CommercePrintSettings.Settings s = new CommercePrintSettings.Settings(
                new CommercePrintSettings.Labels(LabelTemplate.A4_65, "en", false, true, false, false),
                new CommercePrintSettings.Receipt(80, "धन्यवाद", "Thank you", true));
        assertEquals(s, CommercePrintSettings.parse(CommercePrintSettings.toStored(s)));
        Map<String, Object> view = CommercePrintSettings.view(s);
        assertEquals("A4_65", ((Map<?, ?>) view.get("labels")).get("default_template"));
        assertEquals(false, ((Map<?, ?>) view.get("labels")).get("show_qr"));
        Map<?, ?> receipt = (Map<?, ?>) view.get("receipt");
        assertEquals(80, receipt.get("width_mm"));
        assertEquals("Thank you", ((Map<?, ?>) receipt.get("footer")).get("en"));
        assertEquals(true, receipt.get("show_logo"));
        // The view round-trips through a PUT body unchanged.
        assertEquals(s, CommercePrintSettings.fromBody(JSON.valueToTree(view), CommercePrintSettings.defaults()));
    }
}
