package vacademy.io.admin_core_service.features.live_session.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsB2;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceLinkSigner;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionRegistrationPaymentResponseDTO;
import vacademy.io.admin_core_service.features.live_session.service.LiveSessionPaymentService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The look-up of a class registration by email or phone for a caller who is signed in. Staff of
 * the class's institute get the registration id and the invoice id; any other signed-in caller
 * gets the answer of a caller without sign-in. The real handler, read rule, caller questions,
 * validator and rule for open routes; the payment service and the link signer are stand-ins.
 */
class PaymentInfoSignedInCallerTest {

    private static final String HERE = "inst-a";
    private static final String THERE = "inst-b";
    private static final String SESSION = "ses-1";
    private static final String EMAIL = "person@example.com";
    private static final String PLATFORM = "platform-1";
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private static final SignedInCaller ADMIN = SignedInCaller.of("admin-1").with(HERE, "ADMIN").selecting(HERE);
    private static final SignedInCaller TEACHER = SignedInCaller.of("teacher-1").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller LEARNER = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
    private static final SignedInCaller OTHER_ADMIN = SignedInCaller.of("other-1").with(THERE, "ADMIN").selecting(THERE);
    private static final SignedInCaller PLATFORM_ADMIN = SignedInCaller.of(PLATFORM).selecting(THERE);

    private static LiveSessionRegistrationPaymentResponseDTO registered() {
        return LiveSessionRegistrationPaymentResponseDTO.builder().registrationId("reg-1").invoiceId("inv-1")
                .paymentRequired(true).paymentStatus("PAID").price(500.0).currency("INR").instituteId(HERE).build();
    }

    /** With the ids, as the page of the person who registered gets it. */
    private static LiveSessionRegistrationPaymentResponseDTO whole() {
        LiveSessionRegistrationPaymentResponseDTO whole = registered();
        whole.setInvoiceId("signed-inv-1");
        return whole;
    }

    /** What a caller without sign-in gets: the fee and whether it is paid, without the two ids. */
    private static LiveSessionRegistrationPaymentResponseDTO withoutIds() {
        LiveSessionRegistrationPaymentResponseDTO without = registered();
        without.setRegistrationId(null);
        without.setInvoiceId(null);
        return without;
    }

    /** The route in one mode of the read rule; the rule for open routes is the one given. */
    private static final class Service {
        final GetRegistrationData controller = new GetRegistrationData(null);
        final LiveSessionPaymentService payments = mock(LiveSessionPaymentService.class);
        int askedWhetherPlatform;
        boolean validatorFails;
        final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup() {
            @Override
            public boolean isPlatformSuperAdmin(CustomUserDetails user) {
                askedWhetherPlatform++;
                if (validatorFails) {
                    throw new IllegalStateException("no answer for " + user.getUserId());
                }
                return user != null && PLATFORM.equals(user.getUserId());
            }
        };

        Service(String reads, String openRoutes) {
            controller.openRouteGuard = new OpenRouteGuard(openRoutes);
            controller.liveSessionPaymentService = payments;
            controller.readRule = new ReadRule(reads);
            controller.readTests = new ReadTestsB2(validator, mock(RecordInstituteResolver.class));
            InvoiceLinkSigner signer = mock(InvoiceLinkSigner.class);
            when(signer.forApp(any())).thenAnswer(call -> call.getArgument(0) == null ? null : "signed-" + call.getArgument(0));
            ReflectionTestUtils.setField(controller, "invoiceLinkSigner", signer);
            when(payments.getPaymentInfo(SESSION, EMAIL, null)).thenAnswer(call -> registered());
        }

        Service(String reads) {
            this(reads, "enforce");
        }

        LiveSessionRegistrationPaymentResponseDTO asks() {
            LiveSessionRegistrationPaymentResponseDTO answer = controller.getPaymentInfo(SESSION, EMAIL, null, null).getBody();
            verify(payments).getPaymentInfo(SESSION, EMAIL, null);
            return answer;
        }
    }

    private final Logger logger = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        levelBefore = logger.getLevel();
        logger.setLevel(Level.INFO);
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
        logger.setLevel(levelBefore);
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private List<String> written() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static void signedIn(Service service, SignedInCaller caller) {
        service.validator.knows(caller);
        CustomUserDetails principal = caller.principal();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
    }

    private static void guest() {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", HERE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @Test
    @DisplayName("off: every signed-in caller gets the ids as before, and nothing is asked about the caller")
    void off() {
        for (SignedInCaller caller : List.of(OTHER_ADMIN, LEARNER, ADMIN)) {
            Service service = new Service("off");
            signedIn(service, caller);
            assertEquals(whole(), service.asks());
            assertEquals(0, service.askedWhetherPlatform);
        }
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("log: a signed-in caller who is not staff of the class's institute gets the ids as before, with one line")
    void log() {
        for (SignedInCaller caller : List.of(OTHER_ADMIN, LEARNER, OTHER_ADMIN.selecting(HERE), ADMIN.selecting(null))) {
            Service service = new Service("log");
            signedIn(service, caller);
            assertEquals(whole(), service.asks());
        }
        String line = "READ_WOULD_REFUSE route=liveSession.paymentInfo reason=not_staff user=%s institute=%s mode=log";
        assertEquals(List.of(line.formatted("other-1", "inst-b"), line.formatted("learner-1", "inst-a"),
                line.formatted("other-1", "inst-a"), line.formatted("admin-1", "-")), written());
    }

    @Test
    @DisplayName("enforce: a signed-in caller who is not staff of the class's institute gets the answer of a caller without sign-in")
    void enforce() {
        Service forAGuest = new Service("enforce");
        guest();
        LiveSessionRegistrationPaymentResponseDTO asAGuest = forAGuest.asks();
        assertEquals(withoutIds(), asAGuest);
        assertEquals(List.of(), written());

        for (SignedInCaller caller : List.of(OTHER_ADMIN, LEARNER, OTHER_ADMIN.selecting(HERE), ADMIN.selecting(null))) {
            Service service = new Service("enforce");
            signedIn(service, caller);
            assertEquals(asAGuest, service.asks());
        }
        String line = "READ_REFUSED route=liveSession.paymentInfo reason=not_staff user=%s institute=%s mode=enforce";
        assertEquals(List.of(line.formatted("other-1", "inst-b"), line.formatted("learner-1", "inst-a"),
                line.formatted("other-1", "inst-a"), line.formatted("admin-1", "-")), written());
    }

    @Test
    @DisplayName("enforce, while the rule for open routes only writes: the caller gets the ids, as a caller without sign-in does")
    void enforceWhereGuestsAreOnlyWritten() {
        Service forAGuest = new Service("enforce", "log");
        guest();
        assertEquals(whole(), forAGuest.asks());

        Service service = new Service("enforce", "log");
        signedIn(service, OTHER_ADMIN);
        assertEquals(whole(), service.asks());
        assertEquals(List.of("READ_REFUSED route=liveSession.paymentInfo reason=not_staff user=other-1 institute=inst-b"
                + " mode=enforce"), written());
    }

    @Test
    @DisplayName("staff of the class's institute and a platform super admin get the ids in every mode, without a line")
    void staff() {
        for (String mode : MODES) {
            for (SignedInCaller caller : List.of(ADMIN, TEACHER, PLATFORM_ADMIN)) {
                Service service = new Service(mode);
                signedIn(service, caller);
                assertEquals(whole(), service.asks());
            }
        }
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("a caller without sign-in is answered as before in every mode, and nothing is asked about one")
    void guests() {
        for (String mode : MODES) {
            Service service = new Service(mode);
            guest();
            assertEquals(withoutIds(), service.asks());
            assertEquals(0, service.askedWhetherPlatform);

            Service onlyWriting = new Service(mode, "log");
            guest();
            assertEquals(whole(), onlyWriting.asks());
        }
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("nobody is registered with that contact: there is nothing to keep back, and no line")
    void nobodyRegistered() {
        for (String mode : MODES) {
            Service service = new Service(mode);
            LiveSessionRegistrationPaymentResponseDTO none = LiveSessionRegistrationPaymentResponseDTO.builder()
                    .paymentRequired(true).price(500.0).currency("INR").instituteId(HERE).build();
            when(service.payments.getPaymentInfo(SESSION, EMAIL, null)).thenReturn(none);
            signedIn(service, OTHER_ADMIN);
            assertEquals(none, service.asks());
            assertEquals(0, service.askedWhetherPlatform);
        }
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("a question about the caller that fails keeps nothing back")
    void theQuestionFails() {
        for (String mode : List.of("log", "enforce")) {
            Service service = new Service(mode);
            service.validatorFails = true;
            signedIn(service, OTHER_ADMIN);
            assertEquals(whole(), service.asks());
        }
        String line = "READ_NOT_CHECKED route=liveSession.paymentInfo reason=not_staff user=other-1 institute=inst-b"
                + " error=IllegalStateException mode=%s";
        assertEquals(List.of(line.formatted("log"), line.formatted("enforce")), written());
    }

    @Test
    @DisplayName("the look-up by registration id is answered as before for everybody")
    void byRegistrationId() {
        for (String mode : MODES) {
            Service service = new Service(mode);
            when(service.payments.getPaymentInfoByRegistrationId(SESSION, "reg-1")).thenAnswer(call -> registered());
            signedIn(service, OTHER_ADMIN);
            assertEquals(whole(), service.controller.getPaymentInfo(SESSION, null, null, "reg-1").getBody());
            guest();
            assertEquals(whole(), service.controller.getPaymentInfo(SESSION, null, null, "reg-1").getBody());
            assertEquals(0, service.askedWhetherPlatform);
        }
        assertEquals(List.of(), written());
    }
}
