package vacademy.io.admin_core_service.features.regional_pricing.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.GuardianLinkCacheService;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.core.security.ReadTestsD;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.regional_pricing.entity.PaymentPlanRegionalPrice;
import vacademy.io.admin_core_service.features.regional_pricing.repository.FxRateRepository;
import vacademy.io.admin_core_service.features.regional_pricing.repository.PaymentPlanRegionalPriceRepository;
import vacademy.io.admin_core_service.features.regional_pricing.service.RegionalPriceService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * GET /v1/regional-pricing/payment-option/{id} for each value of security.reads.mode: whom the
 * regional prices of a payment option are answered to, what a request looks up and which line is
 * written. Spring wires the controller, the service and the rule as in the service; the institute
 * check is the real one, and the repositories and the lookup of a record's institute are mocks over
 * rows kept here.
 */
class RegionalPricingReadsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/admin-core-service/v1/regional-pricing/payment-option/";
    private static final String REFUSED = "You do not have access to this record.";
    private static final List<String> CHECKING = List.of("log", "enforce");
    private static final List<String> MODES = List.of("off", "log", "enforce");

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    private static final String OPTION_HERE = "option-1";
    /** Nothing tells which institute it is of. */
    private static final String OPTION_OF_NOBODY = "option-3";
    private static final String NO_SUCH_OPTION = "option-9";

    private static final SignedInCaller ADMIN = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);
    /** The roles the payment settings and the invite's payment plans are used with. */
    private static final List<SignedInCaller> STAFF_HERE = List.of(ADMIN,
            SignedInCaller.of("staff-2").with(HERE, "COUNSELLOR").selecting(HERE),
            SignedInCaller.of("staff-3").with(HERE, "STUDENT", "ADMIN").selecting(HERE),
            SignedInCaller.of("staff-4").with(HERE, "ACCOUNTS DESK").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "TEACHER").with(ELSEWHERE, "ADMIN").selecting(HERE));
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    private static final SignedInCaller LEARNER_HERE = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);

    /** Signed in, and not staff of this institute as the request is made. */
    private static final List<SignedInCaller> NOT_STAFF_HERE = List.of(STAFF_ELSEWHERE, LEARNER_HERE,
            SignedInCaller.of("parent-1").with(HERE, "PARENT").selecting(HERE),
            SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
            SignedInCaller.of("staff-5").with(HERE, "TEACHER").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE),
            ADMIN.selecting(null),
            SignedInCaller.of("nobody-1").selecting(HERE));

    private final PaymentOptionRepository options = mock(PaymentOptionRepository.class);
    private final PaymentPlanRegionalPriceRepository prices = mock(PaymentPlanRegionalPriceRepository.class);
    private final FxRateRepository rates = mock(FxRateRepository.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianLinkCacheService guardianLinks = mock(GuardianLinkCacheService.class);
    private final ValidatorWithRoleLookup validator = spy(new ValidatorWithRoleLookup());
    private final Collaborators behind = Collaborators
            .of(RegionalPricingController.class, RegionalPriceService.class, ReadTestsD.class)
            .without(ReadRule.class, ReadTestsD.class, RegionalPriceService.class)
            .with(PaymentOptionRepository.class, options)
            .with(PaymentPlanRegionalPriceRepository.class, prices)
            .with(FxRateRepository.class, rates)
            .with(RecordInstituteResolver.class, records)
            .with(GuardianLinkCacheService.class, guardianLinks)
            .with(InstituteAccessValidator.class, validator);

    private final Map<String, PaymentOption> optionById = new LinkedHashMap<>();
    private final Map<String, String> instituteOfOption = new LinkedHashMap<>();

    private final Logger ruleLog = (Logger) LoggerFactory.getLogger(ReadRule.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        option(OPTION_HERE, HERE);
        option(OPTION_OF_NOBODY, null);

        when(options.findById(any())).thenAnswer(call -> Optional.ofNullable(optionById.get(call.<String>getArgument(0))));
        when(prices.findByPaymentPlanIdInAndStatus(any(), eq("ACTIVE"))).thenAnswer(call ->
                call.<Collection<String>>getArgument(0).stream().map(RegionalPricingReadsTest::priceOf).toList());
        when(rates.findById(any())).thenReturn(Optional.empty());
        when(records.institutesOf(eq(InstituteRecord.PAYMENT_OPTION), any())).thenAnswer(call -> {
            Map<String, Set<String>> found = new LinkedHashMap<>();
            for (String id : call.<Collection<String>>getArgument(1)) {
                if (optionById.containsKey(id)) {
                    Set<String> of = found.computeIfAbsent(id, k -> new LinkedHashSet<>());
                    if (instituteOfOption.get(id) != null) {
                        of.add(instituteOfOption.get(id));
                    }
                }
            }
            return found;
        });

        levelBefore = ruleLog.getLevel();
        ruleLog.setLevel(Level.INFO);
        logs.start();
        ruleLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ruleLog.detachAppender(logs);
        ruleLog.setLevel(levelBefore);
    }

    private void option(String id, String institute) {
        String n = id.substring(id.length() - 1);
        PaymentPlan plan = new PaymentPlan();
        plan.setId("plan-" + n);
        plan.setName("Stored plan " + n);
        plan.setActualPrice(4321);
        plan.setElevatedPrice(5432);
        plan.setCurrency("INR");
        PaymentOption option = new PaymentOption();
        option.setId(id);
        option.setName("Stored option " + n);
        option.setRegionalPricingEnabled(true);
        option.setRegionalPricingCurrencies("EUR");
        option.setPaymentPlans(List.of(plan));
        optionById.put(id, option);
        instituteOfOption.put(id, institute);
    }

    private static PaymentPlanRegionalPrice priceOf(String planId) {
        PaymentPlanRegionalPrice price = new PaymentPlanRegionalPrice();
        price.setId("price-of-" + planId);
        price.setPaymentPlanId(planId);
        price.setCurrency("EUR");
        price.setActualPrice(new BigDecimal("47.50"));
        price.setPriceSource("AUTO");
        price.setStatus("ACTIVE");
        return price;
    }

    // ── requests, answers and what they leave behind ───────────────────────────────────────

    private record Answer(int status, String body) {
    }

    private RuleDeployment service(String mode) {
        return behind.giveTo(RuleDeployment.readingIn(mode))
                .start(ReadRule.class, ReadTestsD.class, RegionalPriceService.class, RegionalPricingController.class);
    }

    /** One request to a service started with {@code mode}; what it asked of the mocks stays to be checked. */
    private Answer answer(String mode, SignedInCaller caller, String optionId) throws Exception {
        if (caller != null) {
            validator.knows(caller);
        }
        try (RuleDeployment service = service(mode)) {
            logs.list.clear(); // the line written at startup has its own test
            clearInvocations(behind.mocks());
            clearInvocations(validator, records, guardianLinks, options, prices, rates);
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.get(ROUTE + optionId);
            MockHttpServletResponse response = service.routes(RegionalPricingController.class)
                    .perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
            return new Answer(response.getStatus(), response.getContentAsString());
        }
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String word, SignedInCaller caller, String mode) {
        return word + " route=regionalPricing.paymentOption reason=not_staff user=" + caller.userId()
                + " institute=" + (caller.selected() == null ? "-" : caller.selected()) + " mode=" + mode;
    }

    /** The prices of the option with its plans, as the route gives them with the switch off. */
    private static void assertPrices(String optionId, Answer answer) throws Exception {
        String n = optionId.substring(optionId.length() - 1);
        assertEquals(200, answer.status(), answer.body());
        JsonNode body = JSON.readTree(answer.body());
        assertEquals(optionId, body.path("payment_option_id").asText());
        assertTrue(body.path("enabled").asBoolean());
        assertEquals("EUR", body.path("currencies").path(0).asText());
        JsonNode plan = body.path("plans").path(0);
        assertEquals("plan-" + n, plan.path("payment_plan_id").asText());
        assertEquals("Stored plan " + n, plan.path("name").asText());
        assertEquals(4321, plan.path("base_actual_price").asInt());
        assertEquals("price-of-plan-" + n, plan.path("regional_prices").path(0).path("id").asText());
        assertEquals("47.5", plan.path("regional_prices").path(0).path("actual_price").asText());
    }

    /** 403 in plain words; nothing of the option in it, and no row of it read. */
    private void assertRefused(Answer answer) throws Exception {
        assertEquals(403, answer.status(), answer.body());
        ObjectNode body = (ObjectNode) JSON.readTree(answer.body());
        assertEquals(REFUSED, body.get("ex").asText());
        // The time of the answer may hold any digits.
        body.remove("date");
        for (String told : List.of("Stored", "plan-", "price-of", "4321", "5432", "47.5", "EUR", "INR")) {
            assertFalse(body.toString().contains(told), told + " in " + body);
        }
        verifyNoInteractions(options, prices, rates);
        verifyNoInteractions(behind.mocks());
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── who is answered ────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the option's institute are answered in every mode: admins, counsellors and an institute's own roles; one lookup, no line")
    void staffOfItsInstitute() throws Exception {
        for (SignedInCaller staff : STAFF_HERE) {
            Answer off = answer("off", staff, OPTION_HERE);
            assertPrices(OPTION_HERE, off);
            assertEquals(List.of(), lines(), "off " + staff);
            verifyNoInteractions(validator, records, guardianLinks);

            for (String mode : CHECKING) {
                assertEquals(off, answer(mode, staff, OPTION_HERE), mode + " " + staff);
                assertEquals(List.of(), lines(), mode + " " + staff);
                verify(records).institutesOf(InstituteRecord.PAYMENT_OPTION, List.of(OPTION_HERE));
                verifyNoMoreInteractions(records);
                verifyNoInteractions(guardianLinks);
            }
        }
    }

    @Test
    @DisplayName("anyone else is answered as before in off and log, with one line in log, and gets 403 in enforce")
    void anyoneElse() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            Answer off = answer("off", caller, OPTION_HERE);
            assertPrices(OPTION_HERE, off);
            assertEquals(List.of(), lines(), "off " + caller);
            verifyNoInteractions(validator, records, guardianLinks);

            assertEquals(off, answer("log", caller, OPTION_HERE), "log " + caller);
            assertEquals(List.of(line("READ_WOULD_REFUSE", caller, "log")), lines());

            assertRefused(answer("enforce", caller, OPTION_HERE));
            assertEquals(List.of(line("READ_REFUSED", caller, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("only staff where the request is made are looked up; a learner, a parent and a caller without a role cost no lookup")
    void lookupsOfThoseWhoAreNotStaff() throws Exception {
        for (SignedInCaller caller : NOT_STAFF_HERE) {
            boolean staffWhereAsked = ELSEWHERE.equals(caller.selected());
            for (String mode : CHECKING) {
                answer(mode, caller, OPTION_HERE);
                if (staffWhereAsked) {
                    verify(records).institutesOf(InstituteRecord.PAYMENT_OPTION, List.of(OPTION_HERE));
                    verifyNoMoreInteractions(records);
                } else {
                    verifyNoInteractions(records);
                }
            }
        }
    }

    @Test
    @DisplayName("a request without a signed-in caller on it does not reach the handler, in any mode")
    void noCallerOnTheRequest() throws Exception {
        Answer off = answer("off", null, OPTION_HERE);
        assertEquals(400, off.status(), off.body());
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, null, OPTION_HERE), mode);
            assertEquals(List.of(), lines(), mode);
            verifyNoInteractions(validator, records, options);
        }
    }

    @Test
    @DisplayName("an option that belongs to no institute is answered to no staff in enforce")
    void anOptionOfNoInstitute() throws Exception {
        for (SignedInCaller staff : List.of(ADMIN, STAFF_ELSEWHERE)) {
            Answer off = answer("off", staff, OPTION_OF_NOBODY);
            assertPrices(OPTION_OF_NOBODY, off);
            assertEquals(off, answer("log", staff, OPTION_OF_NOBODY), "log " + staff);
            assertEquals(List.of(line("READ_WOULD_REFUSE", staff, "log")), lines());
            assertRefused(answer("enforce", staff, OPTION_OF_NOBODY));
            assertEquals(List.of(line("READ_REFUSED", staff, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("an id no option has: answered as before in off and log, with a line in log; 403 in enforce, as for an option of another institute")
    void noSuchOption() throws Exception {
        for (SignedInCaller caller : List.of(ADMIN, LEARNER_HERE, STAFF_ELSEWHERE)) {
            Answer off = answer("off", caller, NO_SUCH_OPTION);
            assertEquals(510, off.status(), off.body());
            assertEquals("Payment option not found: " + NO_SUCH_OPTION, JSON.readTree(off.body()).get("ex").asText());
            assertEquals(List.of(), lines());

            Answer log = answer("log", caller, NO_SUCH_OPTION);
            assertEquals(510, log.status(), log.body());
            assertEquals("Payment option not found: " + NO_SUCH_OPTION, JSON.readTree(log.body()).get("ex").asText());
            assertEquals(List.of(line("READ_WOULD_REFUSE", caller, "log")), lines());

            assertRefused(answer("enforce", caller, NO_SUCH_OPTION));
            assertEquals(List.of(line("READ_REFUSED", caller, "enforce")), lines());
        }
    }

    @Test
    @DisplayName("when the institute cannot be looked up, staff are answered and the failed check is written")
    void lookupFails() throws Exception {
        Answer off = answer("off", ADMIN, OPTION_HERE);
        when(records.institutesOf(any(), any())).thenThrow(new IllegalStateException("no connection to " + OPTION_HERE));
        for (String mode : CHECKING) {
            assertEquals(off, answer(mode, ADMIN, OPTION_HERE), mode);
            assertEquals(List.of("READ_NOT_CHECKED route=regionalPricing.paymentOption reason=not_staff user=staff-1"
                    + " institute=" + HERE + " error=IllegalStateException mode=" + mode), lines());
        }
    }

    @Test
    @DisplayName("a platform super admin is answered in every mode, also for an option of no institute, with no line and nothing looked up")
    void aPlatformSuperAdmin() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(platform.userId())) {
            for (String mode : MODES) {
                for (String optionId : List.of(OPTION_HERE, OPTION_OF_NOBODY)) {
                    assertPrices(optionId, answer(mode, platform, optionId));
                    assertEquals(List.of(), lines(), mode);
                    verifyNoInteractions(records, guardianLinks);
                }
                Answer none = answer(mode, platform, NO_SUCH_OPTION);
                assertEquals(510, none.status(), none.body());
                assertEquals(List.of(), lines(), mode);
            }
            // The list does not make another caller pass.
            assertRefused(answer("enforce", LEARNER_HERE, OPTION_HERE));
        }
    }

    @Test
    @DisplayName("whose option it is decides: once it belongs to the other institute, that institute's staff are answered and this one's are not")
    void theInstituteOfTheOptionDecides() throws Exception {
        instituteOfOption.put(OPTION_HERE, ELSEWHERE);
        assertPrices(OPTION_HERE, answer("enforce", STAFF_ELSEWHERE, OPTION_HERE));
        assertEquals(List.of(), lines());
        assertRefused(answer("enforce", ADMIN, OPTION_HERE));
        assertEquals(List.of(line("READ_REFUSED", ADMIN, "enforce")), lines());
    }
}
