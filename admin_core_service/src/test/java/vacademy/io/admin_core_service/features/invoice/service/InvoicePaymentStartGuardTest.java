package vacademy.io.admin_core_service.features.invoice.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.GuardedChild;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.centre.service.CentreResolver;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Starting an invoice's payment from a signed-in session: the person the invoice is for, a
 * linked guardian and staff of the invoice's institute, with both values of
 * security.invoice-pay-start.mode. The real {@link InstituteAccessValidator} and the real centre
 * record rule run with the clientId header set; the guardian link (auth_service) and the invoice
 * lookup are mocked.
 */
class InvoicePaymentStartGuardTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String INVOICE = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String PAYER = "learner-1";
    private static final String CENTRE = "centre-1";
    private static final String OTHER_CENTRE = "centre-2";
    private static final String OTHER_PERSON = "INVOICE_PAY_START_OTHER_PERSON";
    private static final String LOOKUP_FAILED = "INVOICE_PAY_START_LOOKUP_FAILED";

    private final InvoiceRepository invoices = mock(InvoiceRepository.class);
    private final GuardianAccessGuard guardianAccessGuard = mock(GuardianAccessGuard.class);
    private final InstituteAccessValidator validator = ValidatorSwitches.off(new InstituteAccessValidator());
    private final CentreResolver centreResolver = mock(CentreResolver.class);
    private CentreScopeGuard centreScopeGuard;
    private ListAppender<ILoggingEvent> logs;
    private Level levelBefore;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        // CENTRE_SETTING is absent, so nobody is limited to a centre unless a test says so.
        ObjectProvider<InstituteSettingService> settings = mock(ObjectProvider.class);
        when(settings.getObject()).thenReturn(mock(InstituteSettingService.class));
        centreScopeGuard = spy(new CentreScopeGuard(mock(BranchScope.class), validator, centreResolver, settings,
                mock(ObjectProvider.class), new ObjectMapper()));
        invoice(PAYER, INSTITUTE, CENTRE);
        clientId(INSTITUTE);
        Logger logger = (Logger) LoggerFactory.getLogger(InvoicePaymentStartGuard.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        Logger logger = (Logger) LoggerFactory.getLogger(InvoicePaymentStartGuard.class);
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
        RequestContextHolder.resetRequestAttributes();
    }

    private InvoicePaymentStartGuard guard(String mode) {
        return new InvoicePaymentStartGuard(invoices, validator, guardianAccessGuard, centreScopeGuard, mode);
    }

    private void invoice(String userId, String instituteId, String centreId) {
        Invoice invoice = new Invoice();
        invoice.setId(INVOICE);
        invoice.setUserId(userId);
        invoice.setInstituteId(instituteId);
        invoice.setSubOrgId(centreId);
        invoice.setStatus("PENDING_PAYMENT");
        when(invoices.findById(INVOICE)).thenReturn(Optional.of(invoice));
    }

    private static void clientId(String id) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (id != null) {
            request.addHeader("clientId", id);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** Root flag set on every principal: learners and staff alike carry it, and it decides nothing here. */
    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** Puts {@code userId} on the platform allowlist for the duration of the returned scope. */
    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class);
        util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(inv -> userId.equals(inv.getArgument(0)));
        util.when(() -> SuperAdminAuthUtil.requireSuperAdmin(any())).thenAnswer(inv -> {
            CustomUserDetails user = inv.getArgument(0);
            if (user == null || !userId.equals(user.getUserId())) {
                throw new VacademyException("Super admin access required");
            }
            return null;
        });
        return util;
    }

    private List<String> written() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** Both switch values: the payment may start and nothing is written. */
    private void assertMayStart(CustomUserDetails caller) {
        logs.list.clear();
        assertDoesNotThrow(() -> guard("log").check(caller, INVOICE));
        assertDoesNotThrow(() -> guard("enforce").check(caller, INVOICE));
        assertEquals(List.of(), written());
    }

    /** log: the payment may start and one line is written. enforce: 403 and the same line. */
    private ForbiddenException assertOutsideTheRule(CustomUserDetails caller, String reason) {
        String line = OTHER_PERSON + " user=" + caller.getUserId() + " institute=" + INSTITUTE + " reason=" + reason;
        logs.list.clear();
        assertDoesNotThrow(() -> guard("log").check(caller, INVOICE));
        assertEquals(List.of(line + " mode=log"), written());
        logs.list.clear();
        ForbiddenException refused = assertThrows(ForbiddenException.class, () -> guard("enforce").check(caller, INVOICE));
        assertEquals(List.of(line + " mode=enforce"), written());
        return refused;
    }

    /** log: the payment may start and the failed lookup is written. enforce: 503 and the same line. */
    private void assertCouldNotBeChecked(CustomUserDetails caller, String institute, String error) {
        String line = LOOKUP_FAILED + " user=" + caller.getUserId() + " institute=" + institute + " error=" + error;
        logs.list.clear();
        assertDoesNotThrow(() -> guard("log").check(caller, INVOICE));
        assertEquals(List.of(line + " mode=log"), written());
        logs.list.clear();
        VacademyException refused = assertThrows(VacademyException.class, () -> guard("enforce").check(caller, INVOICE));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatus());
        assertEquals(List.of(line + " mode=enforce"), written());
    }

    // ---- who may start the payment -----------------------------------------------------

    @Test
    @DisplayName("the person the invoice is for may start it, with or without a clientId")
    void thePersonTheInvoiceIsFor() {
        assertMayStart(principal(PAYER, "STUDENT"));
        // An app that sends no clientId: the sign-in carries no roles at all.
        clientId(null);
        assertMayStart(principal(PAYER));
        // Signed in to another institute the same person also belongs to.
        clientId(OTHER_INSTITUTE);
        assertMayStart(principal(PAYER, "STUDENT"));
        verifyNoInteractions(guardianAccessGuard);
        verify(centreScopeGuard, never()).requireRecord(any(), any(), any(), any());
    }

    @Test
    @DisplayName("a guardian linked to the person the invoice is for may start it")
    void aLinkedGuardian() {
        CustomUserDetails parent = principal("parent-1", "PARENT");
        when(guardianAccessGuard.requireLinkedChild(parent, PAYER))
                .thenReturn(new GuardedChild(PAYER, INSTITUTE, List.of("ps-1"), "Child"));
        assertMayStart(parent);
    }

    @Test
    @DisplayName("a guardian of someone else, or signed in to another institute, is outside the rule")
    void aGuardianOfSomeoneElse() {
        CustomUserDetails notLinked = principal("parent-2", "PARENT");
        when(guardianAccessGuard.requireLinkedChild(notLinked, PAYER))
                .thenThrow(new ForbiddenException("Child is not linked to this guardian"));
        assertOutsideTheRule(notLinked, InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);

        // Linked, and the child is enrolled where the guardian signed in, but the invoice is of another institute.
        clientId(OTHER_INSTITUTE);
        CustomUserDetails elsewhere = principal("parent-3", "PARENT");
        when(guardianAccessGuard.requireLinkedChild(elsewhere, PAYER))
                .thenReturn(new GuardedChild(PAYER, OTHER_INSTITUTE, List.of("ps-9"), "Child"));
        assertOutsideTheRule(elsewhere, InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
    }

    @Test
    @DisplayName("admin, teacher and custom staff roles of the invoice's institute may start it")
    void staffOfTheInvoicesInstitute() {
        assertMayStart(principal("admin", "ADMIN"));
        assertMayStart(principal("teacher", "TEACHER"));
        assertMayStart(principal("accountant", "ACCOUNTANT", "SOME_PERMISSION"));
        verifyNoInteractions(guardianAccessGuard);
    }

    @Test
    @DisplayName("a platform super admin may start it from any sign-in")
    void aPlatformSuperAdmin() {
        clientId(null);
        CustomUserDetails platform = principal("platform-admin");
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-admin")) {
            assertMayStart(platform);
        }
        // Not on the list: the root flag alone admits nobody.
        assertOutsideTheRule(platform, InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
    }

    @Test
    @DisplayName("staff limited to another centre are outside the rule; their own centre's invoices are theirs")
    void staffLimitedToACentre() {
        CustomUserDetails otherCentre = principal("centre-staff-2", "CENTRE MANAGER");
        doReturn(new LinkedHashSet<>(List.of(OTHER_CENTRE))).when(centreScopeGuard).callerCentres(same(otherCentre), any());
        ForbiddenException refused = assertOutsideTheRule(otherCentre, InvoicePaymentStartGuard.OUTSIDE_CENTRE);
        assertEquals("Access denied: this record belongs to another centre", refused.getMessage());

        CustomUserDetails sameCentre = principal("centre-staff-1", "CENTRE MANAGER");
        doReturn(new LinkedHashSet<>(List.of(CENTRE))).when(centreScopeGuard).callerCentres(same(sameCentre), any());
        assertMayStart(sameCentre);

        // An invoice with no centre is judged by its learner's enrolment.
        invoice(PAYER, INSTITUTE, null);
        when(centreResolver.learnerInAnyCentre(eq(PAYER), any())).thenReturn(true);
        assertMayStart(otherCentre);
        when(centreResolver.learnerInAnyCentre(eq(PAYER), any())).thenReturn(false);
        assertOutsideTheRule(otherCentre, InvoicePaymentStartGuard.OUTSIDE_CENTRE);
    }

    @Test
    @DisplayName("another learner of the same institute is outside the rule")
    void anotherLearnerOfTheSameInstitute() {
        ForbiddenException refused = assertOutsideTheRule(principal("learner-2", "STUDENT"),
                InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
        assertEquals("Access denied: only the person this invoice is for, their guardian or institute staff can pay it",
                refused.getMessage());
        // A learner who also holds TEACHER from self-signup is still a learner.
        assertOutsideTheRule(principal("learner-3", "STUDENT", "TEACHER"), InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
        verifyNoInteractions(guardianAccessGuard);
    }

    @Test
    @DisplayName("a member of another institute is outside the rule: the institute is the invoice's own")
    void aMemberOfAnotherInstitute() {
        clientId(OTHER_INSTITUTE);
        assertOutsideTheRule(principal("admin-2", "ADMIN"), InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
        assertOutsideTheRule(principal("learner-9", "STUDENT"), InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
        // Naming the invoice's institute as clientId gives no role there: the sign-in carries none.
        clientId(INSTITUTE);
        assertOutsideTheRule(principal("admin-2"), InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
        // No clientId at all.
        clientId(null);
        assertOutsideTheRule(principal("admin-2"), InvoicePaymentStartGuard.NOT_PAYER_OR_STAFF);
    }

    // ---- lookups ------------------------------------------------------------------------

    @Test
    @DisplayName("an unknown invoice id is left to the route: nothing refused, nothing written")
    void unknownInvoiceId() {
        when(invoices.findById("no-such-invoice")).thenReturn(Optional.empty());
        CustomUserDetails anyone = principal("learner-2", "STUDENT");
        assertDoesNotThrow(() -> guard("log").check(anyone, "no-such-invoice"));
        assertDoesNotThrow(() -> guard("enforce").check(anyone, "no-such-invoice"));
        assertEquals(List.of(), written());
        verifyNoInteractions(guardianAccessGuard);
    }

    @Test
    @DisplayName("the invoice cannot be read: log starts the payment and says so, enforce answers 503")
    void theInvoiceLookupFails() {
        when(invoices.findById(INVOICE)).thenThrow(new IllegalStateException("down"));
        assertCouldNotBeChecked(principal("learner-2", "STUDENT"), null, "IllegalStateException");
    }

    @Test
    @DisplayName("the guardian link cannot be read: log starts the payment and says so, enforce answers 503")
    void theGuardianLinkLookupFails() {
        CustomUserDetails parent = principal("parent-1", "PARENT");
        when(guardianAccessGuard.requireLinkedChild(parent, PAYER)).thenThrow(new VacademyException(
                HttpStatus.SERVICE_UNAVAILABLE, "Guardian link verification is temporarily unavailable"));
        assertCouldNotBeChecked(parent, INSTITUTE, "VacademyException");
    }

    @Test
    @DisplayName("a staff member's centres cannot be read: log starts the payment and says so, enforce answers 503")
    void theCentreLookupFails() {
        CustomUserDetails staff = principal("centre-staff-1", "CENTRE MANAGER");
        doThrow(new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Your access could not be checked just now. Please try again."))
                .when(centreScopeGuard).callerCentres(same(staff), any());
        assertCouldNotBeChecked(staff, INSTITUTE, "VacademyException");
    }

    @Test
    @DisplayName("a failed lookup refuses nobody the rest of the rule admits")
    void aFailedLookupDoesNotRefuseAnAdmittedCaller() {
        // The person the invoice is for needs no lookup beyond the invoice.
        CustomUserDetails payer = principal(PAYER, "STUDENT", "PARENT");
        when(guardianAccessGuard.requireLinkedChild(any(), any())).thenThrow(new VacademyException(
                HttpStatus.SERVICE_UNAVAILABLE, "Guardian link verification is temporarily unavailable"));
        assertMayStart(payer);
        // Staff whose centres cannot be read, who is also a linked guardian of that person.
        CustomUserDetails staffAndParent = principal("admin-parent", "ADMIN", "PARENT");
        doThrow(new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Your access could not be checked just now. Please try again."))
                .when(centreScopeGuard).callerCentres(same(staffAndParent), any());
        doReturn(new GuardedChild(PAYER, INSTITUTE, List.of("ps-1"), "Child"))
                .when(guardianAccessGuard).requireLinkedChild(staffAndParent, PAYER);
        assertMayStart(staffAndParent);
    }

    // ---- the switch and the line --------------------------------------------------------

    @Test
    @DisplayName("only the value enforce refuses; a missing or unknown value means log")
    void switchValues() {
        CustomUserDetails other = principal("learner-2", "STUDENT");
        for (String mode : new String[] { null, "", "  ", "log", "LOG", "off", "true", "enforced" }) {
            assertDoesNotThrow(() -> guard(mode).check(other, INVOICE), String.valueOf(mode));
        }
        for (String mode : new String[] { "enforce", " Enforce ", "ENFORCE" }) {
            assertThrows(ForbiddenException.class, () -> guard(mode).check(other, INVOICE), mode);
        }
    }

    @Test
    @DisplayName("the switch is log unless the deployment says enforce")
    void theSwitchIsLogUnlessTheDeploymentSaysSo() throws Exception {
        java.util.Properties props = new java.util.Properties();
        try (java.io.InputStream in = getClass().getResourceAsStream("/application.properties")) {
            props.load(in);
        }
        assertEquals("${SECURITY_INVOICE_PAY_START_MODE:log}", props.getProperty("security.invoice-pay-start.mode"));
        org.springframework.beans.factory.annotation.Value value = InvoicePaymentStartGuard.class.getConstructors()[0]
                .getParameters()[4].getAnnotation(org.springframework.beans.factory.annotation.Value.class);
        assertEquals("${security.invoice-pay-start.mode:log}", value.value());
    }

    @Test
    @DisplayName("ids are written as ids only: anything else becomes invalid")
    void idsInTheLineCarryNoOtherText() {
        CustomUserDetails odd = principal("u-1\n" + OTHER_PERSON + " user=someone-else", "STUDENT");
        assertDoesNotThrow(() -> guard("log").check(odd, INVOICE));
        invoice(PAYER, "inst 1\r\nmore text", CENTRE);
        assertDoesNotThrow(() -> guard("log").check(principal("learner-2", "STUDENT"), INVOICE));
        assertEquals(List.of(
                OTHER_PERSON + " user=invalid institute=" + INSTITUTE + " reason=not_payer_or_staff mode=log",
                OTHER_PERSON + " user=learner-2 institute=invalid reason=not_payer_or_staff mode=log"), written());
    }
}
