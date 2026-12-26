package vacademy.io.admin_core_service.features.invoice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService.TaxComponentShare;

/**
 * A GST invoice that prints CGST and SGST in columns of their own has to show each component's
 * share, and the shares have to add back to the tax charged.
 */
class TaxComponentSharesTest {

    private static final List<Map<String, Object>> CGST_SGST = List.of(
            Map.of("label", "CGST", "rate", 9),
            Map.of("label", "SGST", "rate", 9));

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    @DisplayName("a split already worked out per line is used as is")
    void aggregatedSplitIsUsedAsIs() {
        List<Map<String, Object>> aggregated = List.of(
                Map.of("label", "CGST", "rate", d("9"), "amount", d("12600")),
                Map.of("label", "SGST", "rate", d("9"), "amount", d("12600")));

        List<TaxComponentShare> shares = InvoiceService.taxComponentShares(aggregated, d("25200"), d("0.18"), CGST_SGST);

        assertEquals(2, shares.size());
        assertEquals("CGST", shares.get(0).label());
        assertEquals(d("12600.00"), shares.get(0).amount());
        assertEquals("SGST", shares.get(1).label());
        assertEquals(d("12600.00"), shares.get(1).amount());
    }

    @Test
    @DisplayName("with only a total, the tax is split across the configured components by rate")
    void totalIsSplitByConfiguredRates() {
        List<TaxComponentShare> shares = InvoiceService.taxComponentShares(null, d("25200"), d("0.18"), CGST_SGST);

        assertEquals(2, shares.size());
        assertEquals(d("12600.00"), shares.get(0).amount());
        assertEquals(d("12600.00"), shares.get(1).amount());
        assertEquals(0, shares.get(0).rate().compareTo(d("9")));
        assertEquals(0, shares.get(1).rate().compareTo(d("9")));
    }

    @Test
    @DisplayName("an odd paisa goes to the last component, so the parts add back to the tax")
    void remainderGoesToTheLastComponent() {
        List<TaxComponentShare> shares = InvoiceService.taxComponentShares(null, d("228.57"), null, CGST_SGST);

        assertEquals(d("114.29"), shares.get(0).amount());
        assertEquals(d("114.28"), shares.get(1).amount());
        assertEquals(d("228.57"), shares.get(0).amount().add(shares.get(1).amount()));
    }

    @Test
    @DisplayName("a rate changed on the invoice scales each component's rate, not just the amounts")
    void invoiceRateScalesComponentRates() {
        List<TaxComponentShare> shares = InvoiceService.taxComponentShares(null, d("500"), d("0.05"), CGST_SGST);

        assertEquals(0, shares.get(0).rate().compareTo(d("2.5")));
        assertEquals(0, shares.get(1).rate().compareTo(d("2.5")));
        assertEquals(d("250.00"), shares.get(0).amount());
        assertEquals(d("250.00"), shares.get(1).amount());
    }

    @Test
    @DisplayName("no tax, or no components configured, gives no split at all")
    void nothingToSplit() {
        assertTrue(InvoiceService.taxComponentShares(null, BigDecimal.ZERO, d("0.18"), CGST_SGST).isEmpty());
        assertTrue(InvoiceService.taxComponentShares(null, null, d("0.18"), CGST_SGST).isEmpty());
        assertTrue(InvoiceService.taxComponentShares(null, d("180"), d("0.18"), List.of()).isEmpty());
        assertTrue(InvoiceService.taxComponentShares(null, d("180"), d("0.18"), null).isEmpty());
    }

    @Test
    @DisplayName("a component with no name or no rate is skipped")
    void unnamedOrZeroRateComponentsAreSkipped() {
        List<Map<String, Object>> configured = List.of(
                Map.of("label", "", "rate", 5),
                Map.of("label", "IGST", "rate", "18"),
                Map.of("label", "CESS", "rate", 0));

        List<TaxComponentShare> shares = InvoiceService.taxComponentShares(null, d("180"), null, configured);

        assertEquals(1, shares.size());
        assertEquals("IGST", shares.get(0).label());
        assertEquals(d("180.00"), shares.get(0).amount());
    }
}
