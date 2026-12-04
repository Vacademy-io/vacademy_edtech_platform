package vacademy.io.admin_core_service.features.invoice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The institute invoice list never hands the database a null date bound: Postgres cannot type
 * one ("could not determine data type of parameter $6"), which failed every list without a
 * centre filter and a start date.
 */
class InvoiceListOpenDatesTest {

    private InvoiceService service;
    private InvoiceRepository repository;

    @BeforeEach
    void setUp() {
        service = new InvoiceService();
        repository = mock(InvoiceRepository.class);
        Page<Invoice> empty = new PageImpl<>(List.of());
        when(repository.findByInstituteIdWithFilters(any(), any(), any(), any(), any(), any(Pageable.class))).thenReturn(empty);
        when(repository.findByInstituteIdWithFiltersInCentres(any(), any(), any(), any(), any(), any(), any(Boolean.class),
                any(Pageable.class))).thenReturn(empty);
        ReflectionTestUtils.setField(service, "invoiceRepository", repository);
    }

    @Test
    void noDatesAndNoCentreRunWithFarBounds() {
        service.getInvoicesByInstituteId("inst", null, null, null, null, 0, 20);

        verify(repository).findByInstituteIdWithFilters(eq("inst"), isNull(), isNull(),
                eq(InvoiceService.INVOICE_LIST_EARLIEST), eq(InvoiceService.INVOICE_LIST_LATEST), any(Pageable.class));
    }

    @Test
    void givenDatesArePassedThroughAndAnOpenEndIsFilled() {
        LocalDateTime from = LocalDateTime.of(2026, 11, 1, 0, 0);
        service.getInvoicesByInstituteId("inst", "u1", "PAID", from, null, 0, 20);

        verify(repository).findByInstituteIdWithFilters(eq("inst"), eq("u1"), eq("PAID"), eq(from),
                eq(InvoiceService.INVOICE_LIST_LATEST), any(Pageable.class));
    }

    @Test
    void theCentreFilterKeepsItsBounds() {
        service.getInvoicesByInstituteId("inst", null, null, null, null, 0, 20, List.of("c1"));

        verify(repository).findByInstituteIdWithFiltersInCentres(eq("inst"), isNull(), isNull(),
                eq(InvoiceService.INVOICE_LIST_EARLIEST), eq(InvoiceService.INVOICE_LIST_LATEST), eq(List.of("c1")),
                eq(false), any(Pageable.class));
    }

    @Test
    void theListQueryHasNoNullDateGuard() throws Exception {
        Method query = InvoiceRepository.class.getMethod("findByInstituteIdWithFilters", String.class, String.class,
                String.class, LocalDateTime.class, LocalDateTime.class, Pageable.class);
        String jpql = query.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        assertThat(jpql).doesNotContain(":startDate IS NULL").doesNotContain(":endDate IS NULL");
    }
}
