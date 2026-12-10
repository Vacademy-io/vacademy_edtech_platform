package vacademy.io.admin_core_service.features.invoice.util;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceLineItemData;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GstItemRowsTest {

    private static InvoiceLineItemData line(String type, String name, String amount) {
        return InvoiceLineItemData.builder().itemType(type).description(name).quantity(1)
                .unitPrice(new BigDecimal(amount)).amount(new BigDecimal(amount)).build();
    }

    private static GstItemRows.Tax tax(String rate, String amount) {
        return new GstItemRows.Tax(new BigDecimal(rate), new BigDecimal(amount));
    }

    private static String build(List<InvoiceLineItemData> items, List<GstItemRows.Tax> taxes) {
        return GstItemRows.build(items, taxes, "Online", "999299", v -> "Rs" + v.toPlainString(),
                v -> v.replace("<", "&lt;"));
    }

    private static int count(String haystack, String needle) {
        return haystack.split(java.util.regex.Pattern.quote(needle), -1).length - 1;
    }

    @Test
    void everyLineGetsARowAndTheTaxColumnsAddUpToTheTotals() {
        // 201 + 551 + 151 = 903; 9% of 903 = 81.27
        String html = build(List.of(line("PLAN", "A", "201.00"), line("PLAN", "B", "551.00"),
                line("PLAN", "C", "151.00")), List.of(tax("9", "81.27"), tax("9", "81.27")));

        assertEquals(3, count(html, "<tr>"));
        assertEquals(27, count(html, "<td "));
        assertEquals(2, count(html, "Rs18.09<br/>"));
        assertEquals(2, count(html, "Rs49.59<br/>"));
        // last line takes the remainder: 81.27 - 18.09 - 49.59
        assertEquals(2, count(html, "Rs13.59<br/>"));
    }

    @Test
    void taxLinesAreNotListedAsItems() {
        String html = build(List.of(line("PLAN", "A", "100.00"), line("TAX", "GST", "18.00")),
                List.of(tax("9", "9.00"), tax("9", "9.00")));

        assertEquals(1, count(html, "<tr>"));
        assertFalse(html.contains("GST"));
    }

    @Test
    void mixedRatesLeaveTheLineTaxBlankRatherThanGuess() {
        // only one of the two lines is taxed
        String html = build(List.of(line("PLAN", "A", "100.00"), line("PLAN", "B", "100.00")),
                List.of(tax("9", "9.00"), tax("9", "9.00")));

        assertEquals(2, count(html, "<tr>"));
        assertFalse(html.contains("tax-rate"));
    }

    @Test
    void untaxedInvoicesKeepNineColumns() {
        String html = build(List.of(line("PLAN", "<b>", "100.00")), List.of());

        assertEquals(9, count(html, "<td "));
        assertFalse(html.contains("tax-rate"));
        assertTrue(html.contains("&lt;b>"));
    }

    @Test
    void aLineWithAFormatShowsItAboveTheDetails() {
        String html = GstItemRows.build(List.of(line("PLAN", "A", "100.00"), line("PLAN", "B", "100.00")),
                List.of(tax("9", "18.00"), tax("9", "18.00")), "Online", "999299", v -> "Rs" + v.toPlainString(),
                v -> v.replace("<", "&lt;"), item -> "A".equals(item.getDescription()) ? "E-books <x>" : "");

        assertTrue(html.contains("<td style=\"text-align:left\">E-books &lt;x><br/>Online</td>"));
        // the other line has no format: its Description cell is exactly what it always was
        assertTrue(html.contains("<td style=\"text-align:left\">Online</td>"));
    }

    @Test
    void noFormatLookupLeavesTheRowsExactlyAsBefore() {
        List<InvoiceLineItemData> items = List.of(line("PLAN", "A", "100.00"));
        List<GstItemRows.Tax> taxes = List.of(tax("9", "9.00"), tax("9", "9.00"));
        String before = build(items, taxes);

        assertEquals(before, GstItemRows.build(items, taxes, "Online", "999299", v -> "Rs" + v.toPlainString(),
                v -> v.replace("<", "&lt;"), null));
        assertEquals(before, GstItemRows.build(items, taxes, "Online", "999299", v -> "Rs" + v.toPlainString(),
                v -> v.replace("<", "&lt;"), item -> "  "));
    }

    @Test
    void aFormatWithNoDetailsIsTheWholeCell() {
        String html = GstItemRows.build(List.of(line("PLAN", "A", "100.00")), List.of(tax("9", "9.00"), tax("9", "9.00")),
                "", "999299", v -> "Rs" + v.toPlainString(), v -> v, item -> "Live sessions");

        assertTrue(html.contains("<td style=\"text-align:left\">Live sessions</td>"));
    }
}
