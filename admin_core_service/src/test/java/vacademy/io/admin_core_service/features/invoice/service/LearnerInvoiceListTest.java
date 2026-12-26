package vacademy.io.admin_core_service.features.invoice.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link LearnerInvoiceList#openTo} at its edges: what is asked, and rows that cannot be judged.
 * The list as the service builds it is covered with the route, in InvoiceListWithinCentresTest.
 */
class LearnerInvoiceListTest {

    private final List<Collection<String>> askedAboutInvoices = new ArrayList<>();
    private final List<Collection<String>> askedAboutInstallments = new ArrayList<>();

    private static InvoiceDTO row(String id) {
        return InvoiceDTO.builder().id(id).build();
    }

    private static StudentFeePayment installment(String id) {
        StudentFeePayment installment = new StudentFeePayment();
        installment.setId(id);
        return installment;
    }

    private LearnerInvoiceList.Open openTo(LearnerInvoiceList list, List<InvoiceDTO> shown, Set<String> invoices,
            Set<String> installments) {
        return list.openTo(shown, ids -> {
            askedAboutInvoices.add(List.copyOf(ids));
            return invoices;
        }, ids -> {
            askedAboutInstallments.add(List.copyOf(ids));
            return installments;
        });
    }

    @Test
    void eachRecordIsAskedAboutOnceAndOnlyRecordsBehindTheRowsShown() {
        InvoiceDTO invoice = row("inv-1");
        InvoiceDTO notShown = row("inv-2");
        InvoiceDTO underReceipt = row("rcpt-1");
        InvoiceDTO alsoUnderIt = row("rcpt-1");
        InvoiceDTO plain = row("sfp:c");
        InvoiceDTO hidden = row("sfp:d");
        LearnerInvoiceList list = new LearnerInvoiceList(List.of(invoice, notShown));
        String[] receipt = {"rcpt-1", null, null, null, "R-1", null};
        list.rowAddsUp(underReceipt, installment("a"), receipt);
        list.rowAddsUp(underReceipt, installment("b"), receipt);
        list.rowAddsUp(alsoUnderIt, installment("e"), receipt);
        list.rowAddsUp(plain, installment("c"), null);
        list.rowAddsUp(hidden, installment("d"), null);
        List<InvoiceDTO> shown = List.of(invoice, underReceipt, alsoUnderIt, plain);

        LearnerInvoiceList.Open open = openTo(list, shown, Set.of("inv-1", "rcpt-1"), Set.of("a", "b", "c", "e"));

        assertSame(shown, open.rows());
        assertEquals(0, open.changed());
        assertEquals(List.of(List.of("inv-1", "rcpt-1")), askedAboutInvoices);
        assertEquals(List.of(List.of("a", "b", "e", "c")), askedAboutInstallments);
    }

    @Test
    void nothingIsAskedWhenThereIsNothingToAskAbout() {
        LearnerInvoiceList list = new LearnerInvoiceList(List.of());
        InvoiceDTO plain = row("sfp:c");
        list.rowAddsUp(plain, installment("c"), null);

        assertEquals(0, openTo(list, List.of(), Set.of(), Set.of()).changed());
        assertEquals(1, openTo(list, List.of(plain), Set.of(), Set.of()).changed());
        assertEquals(List.of(), askedAboutInvoices);
        assertEquals(List.of(List.of("c")), askedAboutInstallments);
    }

    @Test
    void aRowThatStandsForNothingKnownOrHasNoIdIsLeftOut() {
        InvoiceDTO invoice = row("inv-1");
        InvoiceDTO withoutId = row(null);
        InvoiceDTO blankId = row(" ");
        InvoiceDTO unknown = row("inv-1");
        InvoiceDTO ofAnInstallmentWithoutId = row("sfp:null");
        LearnerInvoiceList list = new LearnerInvoiceList(List.of(invoice, withoutId, blankId));
        list.rowAddsUp(ofAnInstallmentWithoutId, installment(null), null);
        list.answeredAs(List.of(), (a, b) -> 0);
        List<InvoiceDTO> shown = new ArrayList<>(List.of(invoice, withoutId, blankId, unknown, ofAnInstallmentWithoutId));
        shown.add(null);

        LearnerInvoiceList.Open open = openTo(list, shown, Set.of("inv-1", " ", "null"), Set.of("null"));

        assertEquals(1, open.rows().size());
        assertSame(invoice, open.rows().get(0));
        assertEquals(5, open.changed());
        assertEquals(List.of(List.of("inv-1")), askedAboutInvoices);
        assertEquals(List.of(), askedAboutInstallments);
    }
}
