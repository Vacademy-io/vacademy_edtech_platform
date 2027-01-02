package vacademy.io.admin_core_service.features.invoice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The institute of the invoice a PDF is asked for is read as one plain value: the invoice itself
 * is not loaded for the check, and a shop document counts as no invoice.
 */
class InvoicePdfInstituteLookupTest {

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private InvoiceService service;

    @BeforeEach
    void setUp() {
        service = mock(InvoiceService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "invoiceRepository", invoices);
    }

    @Test
    void anIdThatIsMissingOrBlankAsksNothing() {
        assertEquals(Optional.empty(), service.findPdfInvoiceInstituteId(null));
        assertEquals(Optional.empty(), service.findPdfInvoiceInstituteId(""));
        assertEquals(Optional.empty(), service.findPdfInvoiceInstituteId("  "));
        verifyNoInteractions(invoices);
    }

    @Test
    void anIdThatNamesNoInvoiceIsEmpty() {
        when(invoices.findCourseInvoiceInstituteId("none")).thenReturn(List.of());
        assertEquals(Optional.empty(), service.findPdfInvoiceInstituteId("none"));
    }

    @Test
    void theInstituteOfTheInvoiceIsAnswered() {
        when(invoices.findCourseInvoiceInstituteId("inv-1")).thenReturn(List.of("inst-1"));
        assertEquals(Optional.of("inst-1"), service.findPdfInvoiceInstituteId("inv-1"));
    }

    @Test
    void anInvoiceWithNoInstituteIsAnsweredAsBlankAndNotAsMissing() {
        when(invoices.findCourseInvoiceInstituteId("inv-2")).thenReturn(Arrays.asList((String) null));
        assertEquals(Optional.of(""), service.findPdfInvoiceInstituteId("inv-2"));
    }

    @Test
    void onlyTheOneValueIsAskedForAndTheInvoiceIsNotLoaded() {
        when(invoices.findCourseInvoiceInstituteId("inv-1")).thenReturn(List.of("inst-1"));
        service.findPdfInvoiceInstituteId("inv-1");
        verify(invoices, times(1)).findCourseInvoiceInstituteId("inv-1");
        verify(invoices, never()).findById(any());
        verifyNoMoreInteractions(invoices);
    }

    @Test
    void theLookupRunsInAReadWriteTransaction() throws Exception {
        Method lookup = InvoiceService.class.getMethod("findPdfInvoiceInstituteId", String.class);
        Transactional transactional = lookup.getAnnotation(Transactional.class);
        assertNotNull(transactional);
        assertFalse(transactional.readOnly());
    }

    @Test
    void theQueryAsksForTheInstituteOnlyAndLeavesShopDocumentsOut() throws Exception {
        Method query = InvoiceRepository.class.getMethod("findCourseInvoiceInstituteId", String.class);
        String text = query.getAnnotation(Query.class).value();
        assertTrue(text.startsWith("SELECT i.instituteId FROM Invoice i"), text);
        assertTrue(text.contains("i.id = :id"), text);
        assertTrue(text.contains("i.documentType IS NULL"), text);
        assertFalse(query.getAnnotation(Query.class).nativeQuery());
    }
}
