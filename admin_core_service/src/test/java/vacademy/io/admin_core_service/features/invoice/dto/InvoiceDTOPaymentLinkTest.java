package vacademy.io.admin_core_service.features.invoice.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvoiceDTOPaymentLinkTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private static InvoiceLineItemDTO line(String id, String type, String description, String amount) {
        return InvoiceLineItemDTO.builder().id(id).invoiceId("inv-1").itemType(type).description(description)
                .quantity(1).unitPrice(new BigDecimal(amount)).amount(new BigDecimal(amount)).sourceId("source-" + id)
                .build();
    }

    @Test
    void keepsWhatThePaymentPageShowsAndDropsTheRest() {
        InvoiceDTO invoice = new InvoiceDTO();
        invoice.setId("inv-1");
        invoice.setInvoiceNumber("INV-1");
        invoice.setInstituteId("inst-1");
        invoice.setStatus("PENDING_PAYMENT");
        invoice.setTotalAmount(BigDecimal.TEN);
        invoice.setLineItems(List.of(new InvoiceLineItemDTO()));
        invoice.setUserId("user-1");
        invoice.setPaymentLogId("log-1");
        invoice.setPdfUrl("https://files.example.com/a.pdf");
        invoice.setNotes("internal");
        invoice.setDiscountReason("internal");
        invoice.setPaymentLink("https://pay.example.com/pay/invoice/inv-1-later");

        JsonNode json = new ObjectMapper().registerModule(new JavaTimeModule())
                .valueToTree(invoice.forPaymentLink());

        assertEquals("INV-1", invoice.getInvoiceNumber());
        assertEquals("inst-1", invoice.getInstituteId());
        assertEquals("PENDING_PAYMENT", invoice.getStatus());
        assertEquals(BigDecimal.TEN, invoice.getTotalAmount());
        assertEquals(1, invoice.getLineItems().size());
        String text = json.toString();
        for (String gone : List.of("user-1", "log-1", "a.pdf", "internal\"", "pay.example.com")) {
            assertTrue(!text.contains(gone), gone);
        }
    }

    @Test
    void aCouponsDiscountLineIsNamedWithoutItsCode() {
        InvoiceDTO invoice = new InvoiceDTO();
        invoice.setDiscountAmount(new BigDecimal("350.00"));
        invoice.setLineItems(List.of(
                line("l1", "PLAN", "Course fee", "1000.00"),
                // As enrolment and renewal invoices carry it.
                line("l2", "COUPON_DISCOUNT", "Coupon SAVE20", "-200.00"),
                // As an invoice staff created with a coupon carries it.
                line("l3", "DISCOUNT", "Coupon WELCOME10", "-100.00"),
                // A reduction staff typed in themselves.
                line("l4", "SERVICE", " coupon EARLYBIRD ", "-50.00")));
        JsonNode before = MAPPER.valueToTree(invoice);

        JsonNode after = MAPPER.valueToTree(invoice.withoutCouponCodes());

        assertEquals(List.of("Course fee", "Coupon discount", "Coupon discount", "Coupon discount"),
                invoice.getLineItems().stream().map(InvoiceLineItemDTO::getDescription).toList());
        for (String code : List.of("SAVE20", "WELCOME10", "EARLYBIRD")) {
            assertTrue(!after.toString().contains(code), code);
        }
        // Nothing but those three descriptions changed.
        for (int i = 1; i <= 3; i++) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) before.get("line_items").get(i))
                    .put("description", "Coupon discount");
        }
        assertEquals(before, after);
    }

    @Test
    void everyOtherLineKeepsItsText() {
        InvoiceDTO invoice = new InvoiceDTO();
        invoice.setLineItems(new ArrayList<>(Arrays.asList(
                line("l1", "PLAN", "Course fee", "1000.00"),
                line("l2", "ADMIN_DISCOUNT", "Discount", "-100.00"),
                line("l3", "REFERRAL_REWARD_DISCOUNT", "Referral discount", "-50.00"),
                line("l4", "COUPON_DISCOUNT", "Discount: COUPON_CODE", "-20.00"),
                line("l5", "BASKET_DISCOUNT", "Discount: Class 5 full pack", "-30.00"),
                // Something sold, not a reduction.
                line("l6", "SERVICE", "Coupon book", "250.00"),
                line("l7", "TAX", "GST @ 18%", "180.00"),
                line("l8", "DISCOUNT", null, "-10.00"),
                null)));
        JsonNode before = MAPPER.valueToTree(invoice);

        assertEquals(before, MAPPER.valueToTree(invoice.withoutCouponCodes()));
        assertDoesNotThrow(() -> new InvoiceDTO().withoutCouponCodes());
    }
}
