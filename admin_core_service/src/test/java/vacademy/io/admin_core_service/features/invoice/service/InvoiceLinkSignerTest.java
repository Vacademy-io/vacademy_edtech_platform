package vacademy.io.admin_core_service.features.invoice.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InvoiceLinkSignerTest {

    private static final String ID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String OTHER = "7c9e6679-7425-40de-944b-e07fc1f90ae7";
    private static final Instant NOW = Instant.parse("2026-12-17T06:00:00Z");

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);

    private InvoiceLinkSigner at(Instant when, String before, String until) {
        return new InvoiceLinkSigner(invoices, "a-key", before, until, Clock.fixed(when, ZoneOffset.UTC));
    }

    private InvoiceLinkSigner signer() {
        return at(NOW, "2026-12-17T00:00:00", "2027-03-01T00:00:00");
    }

    private static HttpStatus refused(InvoiceLinkSigner signer, String ref) {
        return assertThrows(VacademyException.class, () -> signer.open(ref)).getStatus();
    }

    private Invoice invoice(String status, String created, String due) {
        Invoice invoice = mock(Invoice.class);
        when(invoice.getId()).thenReturn(ID);
        when(invoice.getStatus()).thenReturn(status);
        when(invoice.getCreatedAt()).thenReturn(LocalDateTime.parse(created));
        when(invoice.getDueDate()).thenReturn(due == null ? null : LocalDateTime.parse(due));
        when(invoices.findById(ID)).thenReturn(Optional.of(invoice));
        return invoice;
    }

    @Test
    void opensItsOwnReferenceUntilItEnds() {
        String ref = signer().forApp(ID);
        assertTrue(ref.matches("[0-9a-z-]+"), ref);
        assertEquals(ID, signer().open(ref));
        assertEquals(ID, at(NOW.plus(Duration.ofDays(7)), "", "").open(ref));
        assertEquals(HttpStatus.GONE, refused(at(NOW.plus(Duration.ofDays(8)), "", ""), ref));
        assertNull(signer().forApp(null));
    }

    @Test
    void refusesAChangedReference() {
        String ref = signer().forApp(ID);
        String[] p = { ref.substring(0, 36), ref.substring(37, ref.length() - 33), ref.substring(ref.length() - 32) };
        assertEquals(HttpStatus.NOT_FOUND, refused(signer(), OTHER + "-" + p[1] + "-" + p[2]));
        assertEquals(HttpStatus.NOT_FOUND, refused(signer(), p[0] + "-zzzzzz-" + p[2]));
        assertEquals(HttpStatus.NOT_FOUND, refused(signer(), p[0] + "-" + p[1] + "-" + "0".repeat(32)));
        assertEquals(HttpStatus.NOT_FOUND, refused(
                new InvoiceLinkSigner(invoices, "another", "", "", Clock.fixed(NOW, ZoneOffset.UTC)), ref));
        for (String odd : new String[] { null, "", "x", ID + "-", ID + "-1", "../" + ID }) {
            assertEquals(HttpStatus.NOT_FOUND, refused(signer(), odd), String.valueOf(odd));
        }
    }

    @Test
    void aSentLinkOutlivesItsDueDate() {
        String soon = signer().forSending(invoice("PENDING_PAYMENT", "2026-12-17T01:00:00", "2026-12-20T00:00:00"));
        assertEquals(ID, at(NOW.plus(Duration.ofDays(59)), "", "").open(soon));
        assertEquals(HttpStatus.GONE, refused(at(NOW.plus(Duration.ofDays(61)), "", ""), soon));
        String late = signer().forSending(invoice("PENDING_PAYMENT", "2026-12-17T01:00:00", "2027-04-01T00:00:00"));
        assertEquals(ID, at(Instant.parse("2027-04-30T00:00:00Z"), "", "").open(late));
        assertEquals(HttpStatus.GONE, refused(at(Instant.parse("2027-05-02T00:00:00Z"), "", ""), late));
    }

    @Test
    void anIdAloneOpensOnlyAnOlderUnpaidInvoice() {
        invoice("PENDING_PAYMENT", "2026-12-16T23:59:00", null);
        assertEquals(ID, signer().open(ID));
        assertEquals(HttpStatus.GONE, refused(at(Instant.parse("2027-03-02T00:00:00Z"), "2026-12-17T00:00:00",
                "2027-03-01T00:00:00"), ID));
        invoice("PENDING_PAYMENT", "2026-12-17T00:00:01", null);
        assertEquals(HttpStatus.NOT_FOUND, refused(signer(), ID));
        for (String status : new String[] { "PAID", "GENERATED", "REJECTED" }) {
            invoice(status, "2026-12-01T00:00:00", null);
            assertEquals(HttpStatus.NOT_FOUND, refused(signer(), ID), status);
        }
        assertEquals(HttpStatus.NOT_FOUND, refused(signer(), OTHER));
    }

    @Test
    void withNoCutoffAnIdIsAcceptedAsBefore() {
        assertEquals(ID, at(NOW, "", "").open(ID));
        verifyNoInteractions(invoices);
    }
}
