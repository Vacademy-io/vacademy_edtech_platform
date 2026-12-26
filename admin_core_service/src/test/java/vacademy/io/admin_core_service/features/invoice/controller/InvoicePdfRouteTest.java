package vacademy.io.admin_core_service.features.invoice.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The PDF of an invoice follows the rule of the invoice: staff of the institute that owns it,
 * within their centres. security.invoice-pdf.mode decides whether the rule applies (enforce),
 * only logs (log, the default) or is skipped (off). With {@code ?as=link} the route answers the
 * address as JSON instead of redirecting to it. The per-learner list, which follows the same
 * switch, is in {@link InvoiceListWithinCentresTest}.
 */
class InvoicePdfRouteTest {

    private static final String INSTITUTE = "inst-1";
    private static final String PDF = "https://files.example.com/inv-1.pdf";

    private InvoiceService invoiceService;
    private InvoiceController controller;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        invoiceService = mock(InvoiceService.class);
        when(invoiceService.findPdfInvoiceInstituteId("inv-1")).thenReturn(Optional.of(INSTITUTE));
        when(invoiceService.resolveOrRegeneratePdfUrl("inv-1")).thenReturn(PDF);
        when(invoiceService.findPdfInvoiceInstituteId("none")).thenReturn(Optional.empty());
        controller = new InvoiceController();
        ReflectionTestUtils.setField(controller, "invoiceService", invoiceService);
        ReflectionTestUtils.setField(controller, "instituteAccessValidator", new InstituteAccessValidator());
        clientId(INSTITUTE);
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(InvoiceController.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(InvoiceController.class)).detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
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

    private void mode(String mode) {
        ReflectionTestUtils.setField(controller, "invoicePdfMode", mode);
    }

    private long lines(String marker) {
        return logs.list.stream().filter(e -> e.getFormattedMessage().startsWith(marker)).count();
    }

    private void assertPdf(ResponseEntity<String> answer) {
        assertEquals(HttpStatus.FOUND, answer.getStatusCode());
        assertEquals(PDF, answer.getHeaders().getFirst("Location"));
    }

    @Test
    void byDefault_everyoneIsAnsweredAsBeforeAndTheRuleOnlyLogs() {
        assertPdf(controller.downloadInvoice("inv-1", principal("staff", "TEACHER")));
        assertEquals(0, lines("INVOICE_PDF_"));

        assertPdf(controller.downloadInvoice("inv-1", principal("learner", "STUDENT")));
        clientId("inst-2");
        assertPdf(controller.downloadInvoice("inv-1", principal("elsewhere", "ADMIN")));
        assertPdf(controller.downloadInvoice("inv-1", null));
        assertEquals(3, lines("INVOICE_PDF_WOULD_REFUSE reason=not_staff_of_institute"));
        assertEquals(0, lines("INVOICE_PDF_REFUSED"));
    }

    @Test
    void enforced_onlyStaffOfTheInstituteThatOwnsTheInvoice() {
        mode("enforce");
        assertPdf(controller.downloadInvoice("inv-1", principal("admin", "ADMIN")));
        assertPdf(controller.downloadInvoice("inv-1", principal("teacher", "TEACHER")));
        assertPdf(controller.downloadInvoice("inv-1", principal("desk", "FRONT DESK", "READ")));

        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", principal("learner", "STUDENT")));
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", principal("none")));
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", null));
        // Staff of another institute, whatever else they are in this one.
        clientId("inst-2");
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", principal("elsewhere", "ADMIN")));
        clientId(null);
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", principal("no-header", "ADMIN")));

        assertEquals(5, lines("INVOICE_PDF_REFUSED reason=not_staff_of_institute"));
        verify(invoiceService, times(3)).resolveOrRegeneratePdfUrl("inv-1");
    }

    @Test
    void enforced_centreStaffOnlyWithinTheirCentres() {
        mode("enforce");
        CentreScopeGuard centres = mock(CentreScopeGuard.class);
        ReflectionTestUtils.setField(controller, "centreScopeGuard", centres);
        CustomUserDetails own = principal("own-centre", "TEACHER");
        CustomUserDetails other = principal("other-centre", "TEACHER");
        doThrow(new ForbiddenException("outside")).when(centres).requireInvoice(eq(other), eq(INSTITUTE), eq("inv-1"));

        assertPdf(controller.downloadInvoice("inv-1", own));
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", other));
        assertEquals(1, lines("INVOICE_PDF_REFUSED reason=outside_centre"));
        // The centre rule is asked only about staff of the institute.
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", principal("learner", "STUDENT")));
        verify(centres, times(2)).requireInvoice(any(), anyString(), anyString());
        verify(invoiceService, times(1)).resolveOrRegeneratePdfUrl("inv-1");
    }

    @Test
    void logMode_theCentreRuleOnlyLogsToo() {
        CentreScopeGuard centres = mock(CentreScopeGuard.class);
        ReflectionTestUtils.setField(controller, "centreScopeGuard", centres);
        CustomUserDetails other = principal("other-centre", "TEACHER");
        doThrow(new ForbiddenException("outside")).when(centres).requireInvoice(eq(other), eq(INSTITUTE), eq("inv-1"));

        assertPdf(controller.downloadInvoice("inv-1", other));
        assertEquals(1, lines("INVOICE_PDF_WOULD_REFUSE reason=outside_centre"));
    }

    @Test
    void anIdThatNamesNoInvoiceIsStillNotFound() {
        for (String mode : List.of("log", "enforce")) {
            mode(mode);
            clientId("inst-2");
            assertEquals(HttpStatus.NOT_FOUND, controller.downloadInvoice("none", principal("elsewhere", "ADMIN")).getStatusCode());
        }
        assertEquals(0, lines("INVOICE_PDF_"));
    }

    @Test
    void enforced_anInvoiceTheCheckDidNotSeeIsNeverResolved() {
        // The check and the route read the invoice separately; the route must not serve what the check did not judge.
        when(invoiceService.findPdfInvoiceInstituteId("unseen")).thenReturn(Optional.empty());
        when(invoiceService.resolveOrRegeneratePdfUrl("unseen")).thenReturn(PDF);

        assertPdf(controller.downloadInvoice("unseen", principal("staff", "TEACHER")));

        mode("enforce");
        assertEquals(HttpStatus.NOT_FOUND, controller.downloadInvoice("unseen", principal("staff", "TEACHER")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.downloadInvoice("unseen", null).getStatusCode());
        verify(invoiceService, times(1)).resolveOrRegeneratePdfUrl("unseen");
    }

    @Test
    void theCheckAsksOnlyForTheInstituteOfTheInvoice() {
        for (String mode : List.of("log", "enforce")) {
            mode(mode);
            assertPdf(controller.downloadInvoice("inv-1", principal("staff", "TEACHER")));
        }
        verify(invoiceService, never()).getInvoiceInstituteId(anyString());
        verify(invoiceService, never()).getInvoiceById(anyString());
    }

    @Test
    void enforced_anInvoiceWithNoInstituteIsRefused() {
        when(invoiceService.findPdfInvoiceInstituteId("inv-1")).thenReturn(Optional.of(""));
        mode("enforce");
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", principal("admin", "ADMIN")));
        verify(invoiceService, never()).resolveOrRegeneratePdfUrl(anyString());
    }

    @Test
    void theModeIsReadLeniently_andAnUnknownValueMeansLog() {
        CustomUserDetails learner = principal("learner", "STUDENT");
        mode(" Enforce ");
        assertThrows(ForbiddenException.class, () -> controller.downloadInvoice("inv-1", learner));
        for (String mode : new String[] { "enforced", "true", "", null }) {
            mode(mode);
            assertPdf(controller.downloadInvoice("inv-1", learner));
        }
        assertEquals(4, lines("INVOICE_PDF_WOULD_REFUSE"));
        assertEquals(1, lines("INVOICE_PDF_REFUSED"));
    }

    @Test
    void theLogLineCarriesIdsOnly() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", "inst 2\nINVOICE_PDF_REFUSED made up");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertPdf(controller.downloadInvoice("inv-1", principal("elsewhere", "ADMIN")));

        List<String> written = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertEquals(List.of("INVOICE_PDF_WOULD_REFUSE reason=not_staff_of_institute user=elsewhere institute=inst-1 client=- invoice=inv-1"),
                written);
    }

    @Test
    void aCentreRuleThatCannotBeAskedChangesNothingInLogModeAndRefusesWhenEnforced() {
        CentreScopeGuard centres = mock(CentreScopeGuard.class);
        ReflectionTestUtils.setField(controller, "centreScopeGuard", centres);
        doThrow(new IllegalStateException("database")).when(centres).requireInvoice(any(), anyString(), anyString());

        assertPdf(controller.downloadInvoice("inv-1", principal("staff", "TEACHER")));
        assertEquals(1, lines("INVOICE_PDF_CHECK_FAILED step=centre"));

        mode("enforce");
        assertThrows(IllegalStateException.class, () -> controller.downloadInvoice("inv-1", principal("staff", "TEACHER")));
        verify(invoiceService, times(1)).resolveOrRegeneratePdfUrl("inv-1");
    }

    @Test
    void aCheckThatCannotBeMadeChangesNothingInLogModeAndRefusesWhenEnforced() {
        when(invoiceService.findPdfInvoiceInstituteId("inv-1")).thenThrow(new IllegalStateException("database"));
        assertPdf(controller.downloadInvoice("inv-1", principal("staff", "TEACHER")));
        assertEquals(1, lines("INVOICE_PDF_CHECK_FAILED step=invoice"));

        mode("enforce");
        assertThrows(IllegalStateException.class, () -> controller.downloadInvoice("inv-1", principal("staff", "TEACHER")));
        verify(invoiceService, times(1)).resolveOrRegeneratePdfUrl("inv-1");
    }

    @Test
    void off_theRuleIsNotAsked() {
        mode("off");
        clientId("inst-2");
        assertPdf(controller.downloadInvoice("inv-1", principal("elsewhere", "STUDENT")));
        verify(invoiceService, never()).findPdfInvoiceInstituteId(anyString());
        assertTrue(logs.list.isEmpty());
    }

    // ------------------------------------------------------------------ the address instead of a redirect

    private static final String ROUTE = "/admin-core-service/v1/invoices/inv-1/download";

    /** The route as mapped, with the handler that turns a refusal into its answer. */
    private MockMvc route() {
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static MockHttpServletRequestBuilder asked(String uri, CustomUserDetails user) {
        return asked(uri, user, INSTITUTE);
    }

    private static MockHttpServletRequestBuilder asked(String uri, CustomUserDetails user, String clientId) {
        return get(uri).header("clientId", clientId).requestAttr("user", user);
    }

    @Test
    void asLink_theAddressOfTheRedirectIsAnsweredAsJson() throws Exception {
        CustomUserDetails staff = principal("staff", "TEACHER");
        MockHttpServletResponse answer = route().perform(asked(ROUTE + "?as=link", staff)).andReturn().getResponse();
        assertEquals(200, answer.getStatus());
        assertEquals("application/json", answer.getContentType());
        assertEquals("{\"url\":\"" + PDF + "\"}", answer.getContentAsString());
        assertNull(answer.getHeader("Location"));
        verify(invoiceService, times(1)).resolveOrRegeneratePdfUrl("inv-1");

        // The address is passed on as it is, whatever it contains.
        String signed = "https://files.example.com/a b/inv-1.pdf?X-Sig=a%2Fb+c&expires=1&name=\"x\"";
        when(invoiceService.resolveOrRegeneratePdfUrl("inv-1")).thenReturn(signed);
        answer = route().perform(asked(ROUTE + "?as=link", staff)).andReturn().getResponse();
        assertEquals(signed, new com.fasterxml.jackson.databind.ObjectMapper().readTree(answer.getContentAsString())
                .get("url").asText());
        assertEquals(signed, route().perform(asked(ROUTE, staff)).andReturn().getResponse().getHeader("Location"));

        // Other parameters do not matter, and of several values of the parameter the first decides.
        for (String query : List.of("?as=link&other=1", "?other=1&as=link", "?as=link&as=other")) {
            answer = route().perform(asked(ROUTE + query, staff)).andReturn().getResponse();
            assertEquals(200, answer.getStatus(), query);
            assertEquals("application/json", answer.getContentType(), query);
            assertNull(answer.getHeader("Location"), query);
        }
    }

    @Test
    void withoutTheParameterOrWithAnotherValueTheRouteRedirects() throws Exception {
        CustomUserDetails staff = principal("staff", "TEACHER");
        for (String query : List.of("", "?as=", "?as=LINK", "?as=redirect", "?as=links", "?link", "?other=link",
                "?as=other&as=link")) {
            MockHttpServletResponse answer = route().perform(asked(ROUTE + query, staff)).andReturn().getResponse();
            assertEquals(302, answer.getStatus(), query);
            assertEquals(PDF, answer.getHeader("Location"), query);
            assertEquals("", answer.getContentAsString(), query);
            assertNull(answer.getContentType(), query);
        }
    }

    @Test
    void asLink_answersWhatTheRedirectAnswersWhenThereIsNoDocumentOrTheCallerIsRefused() throws Exception {
        CustomUserDetails staff = principal("staff", "TEACHER");
        CustomUserDetails outsider = principal("elsewhere", "TEACHER");
        for (String query : List.of("", "?as=link")) {
            // No document: 404 with nothing in it.
            mode("log");
            when(invoiceService.resolveOrRegeneratePdfUrl("inv-1")).thenReturn(" ");
            MockHttpServletResponse none = route().perform(asked(ROUTE + query, staff)).andReturn().getResponse();
            assertEquals(404, none.getStatus(), query);
            assertEquals("", none.getContentAsString(), query);
            // Enforced: an id that names no invoice is 404, another institute's staff and a caller outside the centre 403.
            mode("enforce");
            when(invoiceService.resolveOrRegeneratePdfUrl("inv-1")).thenReturn(PDF);
            assertEquals(404, route().perform(asked(ROUTE.replace("inv-1", "none") + query, staff)).andReturn()
                    .getResponse().getStatus(), query);
            MockHttpServletResponse refused = route().perform(asked(ROUTE + query, outsider, "inst-2"))
                    .andReturn().getResponse();
            assertEquals(403, refused.getStatus(), query);
            assertFalse(refused.getContentAsString().contains(PDF), query);
            CentreScopeGuard centres = mock(CentreScopeGuard.class);
            doThrow(new ForbiddenException("another centre")).when(centres).requireInvoice(staff, INSTITUTE, "inv-1");
            ReflectionTestUtils.setField(controller, "centreScopeGuard", centres);
            assertEquals(403, route().perform(asked(ROUTE + query, staff)).andReturn().getResponse().getStatus(), query);
            ReflectionTestUtils.setField(controller, "centreScopeGuard", null);
        }
        // One refusal line per refused request, the same for both forms.
        assertEquals(4, lines("INVOICE_PDF_REFUSED"));
        assertEquals(2, lines("INVOICE_PDF_REFUSED reason=outside_centre"));
    }

    @Test
    void asLink_inLogModeTheRuleOnlyLogsAsForTheRedirect() throws Exception {
        CustomUserDetails outsider = principal("elsewhere", "TEACHER");
        MockHttpServletResponse answer = route().perform(asked(ROUTE + "?as=link", outsider, "inst-2"))
                .andReturn().getResponse();
        assertEquals(200, answer.getStatus());
        assertEquals("{\"url\":\"" + PDF + "\"}", answer.getContentAsString());
        assertEquals(1, lines("INVOICE_PDF_WOULD_REFUSE reason=not_staff_of_institute"));
    }

    // ------------------------------------------------------------------ start-up

    @Test
    void theModeIsAnnouncedAtStartUpAndAnUnknownValueIsNamedOnce() {
        for (String configured : new String[]{null, "", "log", "enforce", "off", " Enforce "}) {
            mode(configured);
            controller.announcePdfMode();
        }
        assertEquals(0, lines("security.invoice-pdf.mode is not one of"));
        mode("strict");
        controller.announcePdfMode();
        assertEquals(1, lines("security.invoice-pdf.mode is not one of log, enforce, off: using log"));
        assertEquals(4, lines("security.invoice-pdf.mode=log"));
        assertEquals(2, lines("security.invoice-pdf.mode=enforce"));
        assertEquals(1, lines("security.invoice-pdf.mode=off"));
    }
}
