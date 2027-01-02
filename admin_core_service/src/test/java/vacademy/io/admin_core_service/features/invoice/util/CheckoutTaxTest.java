package vacademy.io.admin_core_service.features.invoice.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CheckoutTaxTest {

    private static Map<String, Object> settings(Boolean on, Object byType) {
        Map<String, Object> country = new HashMap<>();
        country.put("taxComponents", List.of(Map.of("label", "CGST", "rate", 9), Map.of("label", "SGST", "rate", 9)));
        if (byType != null) {
            country.put("taxComponentsByPackageType", byType);
        }
        Map<String, Object> settings = new HashMap<>();
        settings.put("country", country);
        if (on != null) {
            settings.put("addTaxAtCheckout", on);
        }
        return settings;
    }

    private static void assertRate(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "rate was " + actual);
    }

    @Test
    void offByDefaultAndWhenMissing() {
        assertRate("0", CheckoutTax.rateFraction(settings(null, null), "COURSE"));
        assertRate("0", CheckoutTax.rateFraction(settings(false, null), "COURSE"));
        assertRate("0", CheckoutTax.rateFraction(null, "COURSE"));
    }

    @Test
    void sumsTheDefaultComponents() {
        assertRate("0.18", CheckoutTax.rateFraction(settings(true, null), "COURSE"));
    }

    @Test
    void aPackageTypeListWinsOverTheDefaultButAnEmptyOneDoesNot() {
        Map<String, Object> byType = Map.of("PRODUCT", List.of(Map.of("label", "GST", "rate", 5)), "COURSE", List.of());

        assertRate("0.05", CheckoutTax.rateFraction(settings(true, byType), "PRODUCT"));
        assertRate("0.18", CheckoutTax.rateFraction(settings(true, byType), "COURSE"));
        assertRate("0.18", CheckoutTax.rateFraction(settings(true, byType), null));
    }

    @Test
    void ignoresComponentsWithoutAUsableRate() {
        Map<String, Object> country = Map.of("taxComponents", List.of(
                Map.of("label", "A", "rate", "abc"), Map.of("label", "B", "rate", -4), Map.of("label", "C", "rate", "2.5")));

        assertRate("0.025", CheckoutTax.rateFraction(Map.of("addTaxAtCheckout", true, "country", country), null));
    }

    @Test
    void addsTaxToThePaisa() {
        BigDecimal eighteen = new BigDecimal("0.18");

        assertEquals(237.18, CheckoutTax.gross(201, eighteen), 0.0);
        assertEquals(178.18, CheckoutTax.gross(151, eighteen), 0.0);
        assertEquals(1770.0, CheckoutTax.gross(1500, eighteen), 0.0);
        assertEquals(60.18, CheckoutTax.gross(51, eighteen), 0.0);
        assertEquals(35.4, CheckoutTax.gross(30, eighteen), 0.0);
    }

    @Test
    void leavesNothingToPayAndNoTaxAlone() {
        assertEquals(0.0, CheckoutTax.gross(0, new BigDecimal("0.18")), 0.0);
        assertEquals(201.0, CheckoutTax.gross(201, BigDecimal.ZERO), 0.0);
        assertEquals(201.0, CheckoutTax.gross(201, null), 0.0);
    }

    @Test
    void theInvoiceCarvesBackTheSameTax() {
        // Invoice math (InvoiceService): subtotal = paid / (1 + rate), tax = paid - subtotal.
        for (double net : new double[] { 51, 121, 151, 201, 251, 401, 551, 1001, 1500 }) {
            BigDecimal paid = BigDecimal.valueOf(CheckoutTax.gross(net, new BigDecimal("0.18")));
            BigDecimal subtotal = paid.divide(new BigDecimal("1.18"), 2, java.math.RoundingMode.HALF_UP);
            assertEquals(0, BigDecimal.valueOf(net).setScale(2).compareTo(subtotal), "net " + net + " came back as " + subtotal);
        }
    }
}
