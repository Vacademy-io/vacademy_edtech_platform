package vacademy.io.admin_core_service.features.invoice.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InvoiceDTOPaymentLinkTest {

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
}
