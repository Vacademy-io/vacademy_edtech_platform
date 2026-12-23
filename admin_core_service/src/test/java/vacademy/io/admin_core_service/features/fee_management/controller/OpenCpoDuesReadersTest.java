package vacademy.io.admin_core_service.features.fee_management.controller;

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
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.GuardianLinkCacheService;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsE;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.fee_management.dto.StudentFeePaymentDTO;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeePaymentRepository;
import vacademy.io.admin_core_service.features.fee_management.service.CpoDuesCalculator;
import vacademy.io.admin_core_service.features.fee_management.service.FeeManagementService;
import vacademy.io.admin_core_service.features.fee_management.service.FeeTrackingService;
import vacademy.io.admin_core_service.features.fee_management.service.OpenCpoFeeService;
import vacademy.io.admin_core_service.features.payments.service.PaymentService;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Who the instalment bills of a plan are answered to on the route that needs no sign-in
 * ({@code GET /open/v1/fee/cpo-dues}), for each value of {@code security.reads.mode}. The route,
 * its service and the rule are the real ones, built by Spring; what is behind them (the bills, the
 * plan's owner, a parent's links) comes from the test.
 */
class OpenCpoDuesReadersTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "inst-1";
    private static final String ELSEWHERE = "inst-2";
    private static final String PLAN = "plan-1";
    private static final String OWNER = "learner-1";

    private static final List<String> MODES = List.of("off", "log", "enforce");

    /** The learner the plan belongs to. */
    private static final SignedInCaller THE_OWNER = SignedInCaller.of(OWNER).with(INSTITUTE, "STUDENT")
            .selecting(INSTITUTE);
    /** A parent the owner is linked to. */
    private static final SignedInCaller A_LINKED_PARENT = SignedInCaller.of("parent-1").with(INSTITUTE, "PARENT")
            .selecting(INSTITUTE);
    /** An admin of the plan's institute, working in it. */
    private static final SignedInCaller STAFF_OF_THE_INSTITUTE = SignedInCaller.of("staff-1").with(INSTITUTE, "ADMIN")
            .selecting(INSTITUTE);
    /** Someone on the platform's list of super admins, with no role anywhere. */
    private static final SignedInCaller A_PLATFORM_SUPER_ADMIN = SignedInCaller.of("platform-1");

    /** People with a sign-in the bills are not for. */
    private static final List<SignedInCaller> OTHERS = List.of(
            // another learner of the same institute
            SignedInCaller.of("learner-2").with(INSTITUTE, "STUDENT").selecting(INSTITUTE),
            // a parent linked to other children only
            SignedInCaller.of("parent-2").with(INSTITUTE, "PARENT").selecting(INSTITUTE),
            // an admin of another institute, working there
            SignedInCaller.of("staff-2").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            // an admin of the plan's institute working in another one: the institute in use decides
            SignedInCaller.of("staff-3").with(INSTITUTE, "ADMIN").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            // an account whose app sends no institute
            SignedInCaller.of("person-1").with(INSTITUTE, "STUDENT").selecting(null));

    private final Logger ruleLog = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Level levelBefore;

    private final List<AnnotationConfigApplicationContext> started = new ArrayList<>();

    private FeeTrackingService feeTracking;
    private RecordInstituteResolver records;
    private GuardianLinkCacheService guardianLinks;
    private ValidatorWithRoleLookup validator;

    @BeforeEach
    void setUp() {
        levelBefore = ruleLog.getLevel();
        ruleLog.setLevel(Level.INFO);
        lines.start();
        ruleLog.addAppender(lines);

        feeTracking = mock(FeeTrackingService.class);
        records = mock(RecordInstituteResolver.class);
        guardianLinks = mock(GuardianLinkCacheService.class);
        validator = new ValidatorWithRoleLookup();

        when(feeTracking.getCpoDuesByUserPlan(OWNER, PLAN)).thenAnswer(call -> bills());
        when(records.planOwner(PLAN)).thenReturn(new RecordInstituteResolver.PlanOwner(OWNER, INSTITUTE));
        when(guardianLinks.childrenOf("parent-1")).thenReturn(List.of(child("learner-9"), child(OWNER)));
        when(guardianLinks.childrenOf("parent-2")).thenReturn(List.of(child("learner-9")));

        withoutSignIn();
    }

    @AfterEach
    void tearDown() {
        started.forEach(AnnotationConfigApplicationContext::close);
        ruleLog.detachAppender(lines);
        ruleLog.setLevel(levelBefore);
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    /** The instalment bills of the plan, as the fee service answers them. */
    private static List<StudentFeePaymentDTO> bills() {
        return List.of(
                StudentFeePaymentDTO.builder().id("bill-1").userId(OWNER).studentName("Alex Sample")
                        .userPlanId(PLAN).cpoId("cpo-1").cpoName("Annual fee").feeTypeName("Tuition")
                        .feeTypeCode("TUITION").amountExpected(new BigDecimal("12000.00"))
                        .adjustmentAmount(new BigDecimal("500.00")).adjustmentReason("Sibling concession")
                        .adjustmentType("DISCOUNT").adjustmentStatus("APPROVED").amountPaid(BigDecimal.ZERO)
                        .status("PENDING").amountDue(new BigDecimal("11500.00")).isOverdue(true).daysOverdue(12L)
                        .build(),
                StudentFeePaymentDTO.builder().id("bill-2").userId(OWNER).userPlanId(PLAN).cpoId("cpo-1")
                        .feeTypeName("Transport").amountExpected(new BigDecimal("3000.00"))
                        .amountPaid(new BigDecimal("3000.00")).status("PAID").amountDue(BigDecimal.ZERO)
                        .isOverdue(false).build());
    }

    private static UserDTO child(String userId) {
        UserDTO child = new UserDTO();
        child.setId(userId);
        return child;
    }

    /**
     * The route as the service starts it, with {@code security.reads.mode} on {@code mode}; null
     * for a deployment that does not set it.
     */
    private OpenCpoFeeController route(String mode) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        Map<String, Object> deployment = new HashMap<>();
        deployment.put("security.reads.same-line-minutes", "0"); // the line of every request is written
        if (mode != null) {
            deployment.put("security.reads.mode", mode);
        }
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("deployment", deployment));
        // What the service is built from besides the rule; only the fee service is called by this route.
        context.getBeanFactory().registerSingleton("studentFeePaymentRepository", mock(StudentFeePaymentRepository.class));
        context.getBeanFactory().registerSingleton("userPlanRepository", mock(UserPlanRepository.class));
        context.getBeanFactory().registerSingleton("paymentService", mock(PaymentService.class));
        context.getBeanFactory().registerSingleton("cpoDuesCalculator", mock(CpoDuesCalculator.class));
        context.getBeanFactory().registerSingleton("feeTrackingService", feeTracking);
        context.getBeanFactory().registerSingleton("feeManagementService", mock(FeeManagementService.class));
        context.getBeanFactory().registerSingleton("paymentOptionRepository", mock(PaymentOptionRepository.class));
        // What the rule's test of the caller is built from.
        context.getBeanFactory().registerSingleton("instituteAccessValidator", validator);
        context.getBeanFactory().registerSingleton("recordInstituteResolver", records);
        context.getBeanFactory().registerSingleton("guardianLinkCacheService", guardianLinks);
        context.register(OpenRouteGuard.class, ReadRule.class, ReadTestsE.class, OpenCpoFeeService.class,
                OpenCpoFeeController.class);
        context.refresh();
        started.add(context);
        lines.list.clear();
        return context.getBean(OpenCpoFeeController.class);
    }

    /** The request of the checkout step: no sign-in, no institute header. */
    private void withoutSignIn() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    /** A request of {@code caller} as the token filter leaves it for a route that needs no sign-in. */
    private void signedIn(SignedInCaller caller) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
        CustomUserDetails principal = caller.principal();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private static String written(Object answer) throws Exception {
        return JSON.writeValueAsString(answer);
    }

    private List<String> ruleLines() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private void forgetCalls() {
        clearInvocations(feeTracking, records, guardianLinks);
        lines.list.clear();
    }

    private static String selectedBy(SignedInCaller caller) {
        return caller.selected() == null ? "-" : caller.selected();
    }

    @Test
    @DisplayName("a request without sign-in is answered in every mode, and nothing is looked up for it")
    void withoutSignInNothingIsAsked() throws Exception {
        for (String mode : MODES) {
            OpenCpoFeeController route = route(mode);
            forgetCalls();
            withoutSignIn();

            ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues(OWNER, PLAN);

            assertEquals(200, answer.getStatusCode().value(), mode);
            assertEquals(written(bills()), written(answer.getBody()), mode);
            verify(feeTracking, times(1)).getCpoDuesByUserPlan(OWNER, PLAN);
            verifyNoInteractions(records, guardianLinks);
            assertEquals(List.of(), ruleLines(), mode);
        }
    }

    @Test
    @DisplayName("a request without sign-in for a pair that does not match gets the fee service's refusal, as it is")
    void withoutSignInThePairIsStillChecked() {
        VacademyException notTheOwner = new VacademyException("UserPlan plan-1 does not belong to user learner-2");
        when(feeTracking.getCpoDuesByUserPlan("learner-2", PLAN)).thenThrow(notTheOwner);
        for (String mode : MODES) {
            OpenCpoFeeController route = route(mode);
            withoutSignIn();

            VacademyException refused = assertThrows(VacademyException.class,
                    () -> route.getCpoDues("learner-2", PLAN));

            assertEquals(notTheOwner, refused, mode);
            verifyNoInteractions(records, guardianLinks);
            assertEquals(List.of(), ruleLines(), mode);
        }
    }

    @Test
    @DisplayName("off: a signed-in caller the bills are not for is answered, and the caller is not tested")
    void offAsksNothing() throws Exception {
        OpenCpoFeeController route = route("off");
        for (SignedInCaller other : OTHERS) {
            forgetCalls();
            signedIn(other);

            ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues(OWNER, PLAN);

            assertEquals(written(bills()), written(answer.getBody()), other.userId());
            verify(feeTracking, times(1)).getCpoDuesByUserPlan(OWNER, PLAN);
            verifyNoInteractions(records, guardianLinks);
            assertEquals(List.of(), ruleLines(), other.userId());
        }
    }

    @Test
    @DisplayName("log: a signed-in caller the bills are not for is answered as before, and one line is written")
    void logAnswersAndWritesOneLine() throws Exception {
        // The mode a deployment has when it sets nothing, and the same mode set by name.
        for (String mode : new String[]{null, "log"}) {
            OpenCpoFeeController route = route(mode);
            for (SignedInCaller other : OTHERS) {
                forgetCalls();
                signedIn(other);

                ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues(OWNER, PLAN);

                assertEquals(200, answer.getStatusCode().value(), other.userId());
                assertEquals(written(bills()), written(answer.getBody()), other.userId());
                verify(feeTracking, times(1)).getCpoDuesByUserPlan(OWNER, PLAN);
                assertEquals(List.of("READ_WOULD_REFUSE route=fee.cpoDues reason=not_own user=" + other.userId()
                        + " institute=" + selectedBy(other) + " mode=log"), ruleLines(), other.userId());
            }
        }
    }

    @Test
    @DisplayName("enforce: a signed-in caller the bills are not for gets 403, and the bills are not read")
    void enforceRefuses() {
        OpenCpoFeeController route = route("enforce");
        for (SignedInCaller other : OTHERS) {
            forgetCalls();
            signedIn(other);

            VacademyException refused = assertThrows(VacademyException.class, () -> route.getCpoDues(OWNER, PLAN),
                    other.userId());

            assertEquals(HttpStatus.FORBIDDEN, refused.getStatus(), other.userId());
            assertEquals("You do not have access to this record.", refused.getMessage(), other.userId());
            verifyNoInteractions(feeTracking);
            assertEquals(List.of("READ_REFUSED route=fee.cpoDues reason=not_own user=" + other.userId()
                    + " institute=" + selectedBy(other) + " mode=enforce"), ruleLines(), other.userId());
        }
    }

    @Test
    @DisplayName("the plan's owner, a parent the owner is linked to and staff of its institute are answered in every mode, without a line")
    void rightfulCallersPass() throws Exception {
        for (String mode : MODES) {
            OpenCpoFeeController route = route(mode);
            for (SignedInCaller rightful : List.of(THE_OWNER, THE_OWNER.selecting(null), A_LINKED_PARENT,
                    A_LINKED_PARENT.selecting(null), STAFF_OF_THE_INSTITUTE)) {
                forgetCalls();
                signedIn(rightful);

                ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues(OWNER, PLAN);

                String who = mode + " " + rightful.userId() + " selecting " + rightful.selected();
                assertEquals(200, answer.getStatusCode().value(), who);
                assertEquals(written(bills()), written(answer.getBody()), who);
                verify(feeTracking, times(1)).getCpoDuesByUserPlan(OWNER, PLAN);
                assertEquals(List.of(), ruleLines(), who);
            }
        }
    }

    @Test
    @DisplayName("a platform super admin is answered in every mode without a lookup; off the list the same account is not")
    void platformSuperAdminPasses() throws Exception {
        for (String mode : MODES) {
            OpenCpoFeeController route = route(mode);
            forgetCalls();
            signedIn(A_PLATFORM_SUPER_ADMIN);
            try (MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class)) {
                allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                        .thenAnswer(call -> "platform-1".equals(call.getArgument(0)));

                assertEquals(written(bills()), written(route.getCpoDues(OWNER, PLAN).getBody()), mode);
            }
            verifyNoInteractions(records, guardianLinks);
            assertEquals(List.of(), ruleLines(), mode);
        }

        // The same account when it is not on the list.
        OpenCpoFeeController route = route("enforce");
        signedIn(A_PLATFORM_SUPER_ADMIN);
        assertEquals(HttpStatus.FORBIDDEN,
                assertThrows(VacademyException.class, () -> route.getCpoDues(OWNER, PLAN)).getStatus());
    }

    @Test
    @DisplayName("what a signed-in request costs: one read of the plan; a parent's links only for a caller who is neither owner nor staff")
    void lookupsPerCaller() {
        OpenCpoFeeController route = route("enforce");

        forgetCalls();
        signedIn(THE_OWNER);
        route.getCpoDues(OWNER, PLAN);
        verify(records, times(1)).planOwner(PLAN);
        verifyNoInteractions(guardianLinks);

        forgetCalls();
        signedIn(STAFF_OF_THE_INSTITUTE);
        route.getCpoDues(OWNER, PLAN);
        verify(records, times(1)).planOwner(PLAN);
        verifyNoInteractions(guardianLinks);

        forgetCalls();
        signedIn(A_LINKED_PARENT);
        route.getCpoDues(OWNER, PLAN);
        verify(records, times(1)).planOwner(PLAN);
        verify(guardianLinks, times(1)).childrenOf("parent-1");

        forgetCalls();
        signedIn(OTHERS.get(0));
        assertThrows(VacademyException.class, () -> route.getCpoDues(OWNER, PLAN));
        verify(records, times(1)).planOwner(PLAN);
        verify(guardianLinks, times(1)).childrenOf("learner-2");
    }

    @Test
    @DisplayName("a plan that cannot be read refuses nobody: the caller is answered and the line says it was not checked")
    void planLookupThatFails() throws Exception {
        when(records.planOwner(PLAN)).thenThrow(new IllegalStateException("no connection"));
        for (String mode : List.of("log", "enforce")) {
            OpenCpoFeeController route = route(mode);
            forgetCalls();
            SignedInCaller other = OTHERS.get(0);
            signedIn(other);

            ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues(OWNER, PLAN);

            assertEquals(written(bills()), written(answer.getBody()), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=fee.cpoDues reason=not_own user=learner-2 institute=inst-1"
                    + " error=IllegalStateException mode=" + mode), ruleLines(), mode);
        }
    }

    @Test
    @DisplayName("a parent's links that cannot be read refuse nobody")
    void linkLookupThatFails() throws Exception {
        when(guardianLinks.childrenOf(any())).thenThrow(new VacademyException("Failed to get children of parent"));
        for (String mode : List.of("log", "enforce")) {
            OpenCpoFeeController route = route(mode);
            for (SignedInCaller caller : List.of(A_LINKED_PARENT, OTHERS.get(0))) {
                forgetCalls();
                signedIn(caller);

                ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues(OWNER, PLAN);

                assertEquals(written(bills()), written(answer.getBody()), mode + " " + caller.userId());
                assertEquals(List.of("READ_NOT_CHECKED route=fee.cpoDues reason=not_own user=" + caller.userId()
                        + " institute=inst-1 error=VacademyException mode=" + mode), ruleLines(), mode);
            }
        }
    }

    @Test
    @DisplayName("a plan that does not exist is answered as before to a signed-in caller: there is no bill to keep back")
    void planThatDoesNotExist() throws Exception {
        when(records.planOwner("plan-9")).thenReturn(null);
        when(feeTracking.getCpoDuesByUserPlan("learner-2", "plan-9")).thenReturn(List.of());
        for (String mode : MODES) {
            OpenCpoFeeController route = route(mode);
            forgetCalls();
            signedIn(OTHERS.get(0));

            ResponseEntity<List<StudentFeePaymentDTO>> answer = route.getCpoDues("learner-2", "plan-9");

            assertEquals("[]", written(answer.getBody()), mode);
            verifyNoInteractions(guardianLinks);
            assertEquals(List.of(), ruleLines(), mode);
        }
    }

    @Test
    @DisplayName("a request without one of the two ids gets the same error as before, before the caller is tested")
    void missingIdsAreAnsweredFirst() {
        OpenCpoFeeController route = route("enforce");
        forgetCalls();
        signedIn(OTHERS.get(0));

        assertEquals("userId is required",
                assertThrows(VacademyException.class, () -> route.getCpoDues(" ", PLAN)).getMessage());
        assertEquals("userPlanId is required",
                assertThrows(VacademyException.class, () -> route.getCpoDues(OWNER, "")).getMessage());

        verifyNoInteractions(records, guardianLinks, feeTracking);
        assertEquals(List.of(), ruleLines());
    }

    @Test
    @DisplayName("the lines carry ids only")
    void linesCarryIdsOnly() {
        OpenCpoFeeController route = route("enforce");
        forgetCalls();
        signedIn(OTHERS.get(0));
        assertThrows(VacademyException.class, () -> route.getCpoDues(OWNER, PLAN));

        String line = ruleLines().get(0);
        // The account's sign-in name and display name, and the plan and its owner, are not in it.
        assertTrue(OTHERS.get(0).principal().getUsername().contains("@example.com"));
        assertFalse(line.contains("@"), line);
        assertFalse(line.contains("Test User"), line);
        assertFalse(line.contains(PLAN), line);
        assertFalse(line.contains(OWNER), line);
        verify(feeTracking, never()).getCpoDuesByUserPlan(any(), any());
    }
}
