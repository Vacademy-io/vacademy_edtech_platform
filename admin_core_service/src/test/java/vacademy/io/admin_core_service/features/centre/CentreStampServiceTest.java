package vacademy.io.admin_core_service.features.centre;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreStampService;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The stamping decisions that need no database: what a new row takes and what is never overwritten. */
class CentreStampServiceTest {

    private final CentreResolver resolver = mock(CentreResolver.class);
    private final CentreStampService service =
            new CentreStampService(resolver, mock(PlatformTransactionManager.class));

    @Test
    void aNewBillTakesItsPlansCentre() {
        when(resolver.centreOfPlan("plan-1")).thenReturn("c1");
        assertEquals("c1", service.centreForNewBills("plan-1"));
        when(resolver.centreOfPlan("plan-2")).thenReturn(null);
        assertNull(service.centreForNewBills("plan-2"));
    }

    @Test
    void aNewPaymentTakesItsPlansCentre() {
        when(resolver.centreOfPlan("plan-1")).thenReturn("c1");
        PaymentLog log = new PaymentLog();
        service.stampNewPaymentLog(log, "plan-1");
        assertEquals("c1", log.getSubOrgId());
    }

    @Test
    void aPaymentThatAlreadyHasACentreIsLeftAlone() {
        PaymentLog log = new PaymentLog();
        log.setSubOrgId("c9");
        service.stampNewPaymentLog(log, "plan-1");
        assertEquals("c9", log.getSubOrgId());
        verifyNoInteractions(resolver);
    }

    @Test
    void aHandRaisedInvoiceTakesTheLearnersOneCentreOrNone() {
        when(resolver.centreOfLearner("u1", "inst")).thenReturn("c1");
        Invoice one = new Invoice();
        service.stampNewInvoiceFromLearner(one, "u1", "inst");
        assertEquals("c1", one.getSubOrgId());

        when(resolver.centreOfLearner("u2", "inst")).thenReturn(null);
        Invoice none = new Invoice();
        service.stampNewInvoiceFromLearner(none, "u2", "inst");
        assertNull(none.getSubOrgId());
    }

    @Test
    void anInvoiceThatAlreadyHasACentreIsLeftAlone() {
        Invoice invoice = new Invoice();
        invoice.setSubOrgId("c9");
        service.stampNewInvoiceFromLearner(invoice, "u1", "inst");
        service.stampNewInvoiceFromPayments(invoice, java.util.List.of("p1"));
        service.stampNewInvoiceFromBills(invoice, java.util.List.of("b1"));
        assertEquals("c9", invoice.getSubOrgId());
        verifyNoInteractions(resolver);
    }

    @Test
    void emptyInputsWriteNothing() {
        assertEquals(0, service.restampOpenBillsOfPlans(java.util.List.of()));
        assertEquals(0, service.restampOpenBillsOfPlans(null));
        assertEquals(0, service.restampOpenBillsOfEnrolment(null, "batch"));
        assertFalse(service.fillPaymentCentre(null));
        assertFalse(service.writePaymentCentre("p1", null));
        assertNull(service.centreOfBills(java.util.List.of()));
        assertNull(service.centreOfPayments(null));
        verifyNoInteractions(resolver);
    }
}
