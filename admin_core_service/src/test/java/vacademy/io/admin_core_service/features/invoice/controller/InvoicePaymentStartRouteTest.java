package vacademy.io.admin_core_service.features.invoice.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.GuardedChild;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoicePaymentStartGuard;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * POST /v1/invoices/{invoiceId}/initiate-payment: with security.invoice-pay-start.mode=log the
 * payment starts for every caller with the same arguments; with enforce it starts only for the
 * person the invoice is for, their guardian and staff of the invoice's institute.
 */
class InvoicePaymentStartRouteTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String INVOICE = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String PAYER = "learner-1";

    private final InvoiceService invoiceService = mock(InvoiceService.class);
    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final GuardianAccessGuard guardianAccessGuard = mock(GuardianAccessGuard.class);
    private final CentreScopeGuard centreScopeGuard = mock(CentreScopeGuard.class);
    private final InstituteAccessValidator validator = ValidatorSwitches.off(new InstituteAccessValidator());
    private final PaymentInitiationRequestDTO clientData = new PaymentInitiationRequestDTO();
    private final PaymentResponseDTO started = new PaymentResponseDTO();

    @BeforeEach
    void setUp() {
        Invoice invoice = new Invoice();
        invoice.setId(INVOICE);
        invoice.setUserId(PAYER);
        invoice.setInstituteId(INSTITUTE);
        when(invoices.findById(INVOICE)).thenReturn(Optional.of(invoice));
        when(invoiceService.initiatePaymentForAdminInvoice(any(), any(), any(), any())).thenReturn(started);
        clientId(INSTITUTE);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private InvoiceController controller(String mode) {
        InvoiceController controller = new InvoiceController();
        ReflectionTestUtils.setField(controller, "invoiceService", invoiceService);
        ReflectionTestUtils.setField(controller, "invoicePaymentStartGuard",
                new InvoicePaymentStartGuard(invoices, validator, guardianAccessGuard, centreScopeGuard, mode));
        return controller;
    }

    private static void clientId(String id) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (id != null) {
            request.addHeader("clientId", id);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private CustomUserDetails linkedGuardian() {
        CustomUserDetails parent = principal("parent-1", "PARENT");
        when(guardianAccessGuard.requireLinkedChild(parent, PAYER))
                .thenReturn(new GuardedChild(PAYER, INSTITUTE, List.of("ps-1"), "Child"));
        return parent;
    }

    @Test
    @DisplayName("log: the payment starts for every caller, with the arguments the request gave")
    void log_startsThePaymentForEveryCaller() {
        InvoiceController controller = controller("log");
        for (CustomUserDetails caller : List.of(principal(PAYER, "STUDENT"), linkedGuardian(),
                principal("admin", "ADMIN"), principal("learner-2", "STUDENT"))) {
            assertSame(started, controller.initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData).getBody());
            verify(invoiceService).initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData);
        }
        // A member of another institute, and a request with no body.
        clientId(OTHER_INSTITUTE);
        CustomUserDetails outsider = principal("admin-2", "ADMIN");
        assertSame(started, controller.initiatePaymentForAdminInvoice(INVOICE, OTHER_INSTITUTE, outsider, null).getBody());
        verify(invoiceService).initiatePaymentForAdminInvoice(INVOICE, OTHER_INSTITUTE, outsider, null);
    }

    @Test
    @DisplayName("enforce: the person the invoice is for, a linked guardian and staff of its institute start it")
    void enforce_startsItForThePayerGuardianAndStaff() {
        InvoiceController controller = controller("enforce");
        for (CustomUserDetails caller : List.of(principal(PAYER, "STUDENT"), linkedGuardian(),
                principal("admin", "ADMIN"), principal("teacher", "TEACHER"))) {
            assertSame(started, controller.initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData).getBody());
            verify(invoiceService).initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData);
        }
        // The person the invoice is for, from an app that sends no clientId and no body.
        clientId(null);
        CustomUserDetails payer = principal(PAYER);
        assertSame(started, controller.initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, payer, null).getBody());
        verify(invoiceService).initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, payer, null);
    }

    @Test
    @DisplayName("enforce: for anyone else no payment is started")
    void enforce_startsNothingForAnyoneElse() {
        InvoiceController controller = controller("enforce");
        assertThrows(ForbiddenException.class, () -> controller.initiatePaymentForAdminInvoice(INVOICE, INSTITUTE,
                principal("learner-2", "STUDENT"), clientData));
        // Staff limited to another centre.
        CustomUserDetails centreStaff = principal("centre-staff-2", "CENTRE MANAGER");
        doThrow(new ForbiddenException("Access denied: this record belongs to another centre"))
                .when(centreScopeGuard).requireRecord(centreStaff, INSTITUTE, null, PAYER);
        assertThrows(ForbiddenException.class,
                () -> controller.initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, centreStaff, clientData));
        // A member of another institute, naming their own institute in the request.
        clientId(OTHER_INSTITUTE);
        assertThrows(ForbiddenException.class, () -> controller.initiatePaymentForAdminInvoice(INVOICE, OTHER_INSTITUTE,
                principal("admin-2", "ADMIN"), clientData));
        verify(invoiceService, never()).initiatePaymentForAdminInvoice(any(), any(), any(), any());
    }

    @Test
    @DisplayName("an unknown invoice id keeps the answer the route gives for it")
    void anUnknownInvoiceIdKeepsItsAnswer() {
        when(invoices.findById("no-such-invoice")).thenReturn(Optional.empty());
        when(invoiceService.initiatePaymentForAdminInvoice(any(), any(), any(), any()))
                .thenThrow(new VacademyException("Invoice not found: no-such-invoice"));
        for (String mode : List.of("log", "enforce")) {
            VacademyException answer = assertThrows(VacademyException.class, () -> controller(mode)
                    .initiatePaymentForAdminInvoice("no-such-invoice", INSTITUTE, principal("learner-2", "STUDENT"), null));
            assertEquals("Invoice not found: no-such-invoice", answer.getMessage());
            assertEquals(HttpStatus.NOT_EXTENDED, answer.getStatus());
        }
    }

    @Test
    @DisplayName("the caller cannot be checked: log starts the payment, enforce answers 503 and starts nothing")
    void aFailedLookup() {
        when(invoices.findById(INVOICE)).thenThrow(new IllegalStateException("down"));
        CustomUserDetails caller = principal("learner-2", "STUDENT");
        VacademyException answer = assertThrows(VacademyException.class,
                () -> controller("enforce").initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
        verify(invoiceService, never()).initiatePaymentForAdminInvoice(any(), any(), any(), any());
        assertSame(started, controller("log").initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData).getBody());
        verify(invoiceService).initiatePaymentForAdminInvoice(INVOICE, INSTITUTE, caller, clientData);
    }
}
