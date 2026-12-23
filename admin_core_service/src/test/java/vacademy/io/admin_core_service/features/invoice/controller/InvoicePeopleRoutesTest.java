package vacademy.io.admin_core_service.features.invoice.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InvoicePersonGuard;
import vacademy.io.admin_core_service.core.security.PeopleStore;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.invoice.dto.AdminCreateInvoiceRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoicePaymentLinkResponseDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoicePreviewResponseDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.user_subscription.service.coupon.AdminDiscountPermissionService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The two routes that make an invoice for the people a request names, create and preview, for each
 * value of security.invoice-person.mode: whether the request reaches the service behind the route,
 * what is answered and which line is written. Spring wires the controller, the rule and the
 * institute check as in the service; the people are rows of an in-memory database that the real
 * lookups read; the service that makes the invoice is a mock.
 */
class InvoicePeopleRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTES = "/admin-core-service/v1/invoices/admin/";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final List<String> BOTH_ROUTES = List.of("create", "preview");
    private static final String REFUSED = "Access denied: this person is not in your institute";

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";
    /** Sub-organizations linked under the institute, one by a link that is no longer active. */
    private static final String SUB = "sub-of-here";
    private static final String CLOSED_SUB = "closed-sub-of-here";
    private static final String SUB_ELSEWHERE = "sub-of-elsewhere";

    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);

    /** A learner, one whose enrolment has ended, two leads, a lead by profile only, a learner of a centre. */
    private static final List<String> KNOWN_HERE = List.of("learner-1", "learner-who-left", "lead-1",
            "child-of-lead-1", "lead-by-profile-1", "centre-learner-1");
    /** On record in a sub-organization linked under the institute, and not in the institute itself. */
    private static final List<String> KNOWN_IN_A_SUB_ORGANIZATION = List.of("sub-learner-1", "sub-lead-1",
            "sub-lead-by-profile-1", "closed-sub-learner-1");
    /** On record in another institute, in a sub-organization of another institute, or nowhere. */
    private static final List<String> OUTSIDE = List.of("outsider-1", "outsider-lead-1", "outsider-by-profile-1",
            "learner-of-another-sub-1", "nobody-1");

    private PeopleStore store;
    private Collaborators collaborators;
    private InvoiceService invoices;
    private AdminDiscountPermissionService discounts;
    private final LogLines log = LogLines.of(InvoicePersonGuard.class);
    private final Map<String, RuleDeployment> services = new LinkedHashMap<>();
    private final Map<String, MockMvc> routes = new HashMap<>();
    /** How many statements the lookups of the last request ran. */
    private int statements;

    @BeforeEach
    void setUp() {
        store = new PeopleStore("invoice_people");
        store.form("form-here", HERE).form("form-elsewhere", ELSEWHERE).form("form-of-sub", SUB);
        store.subOrg(HERE, SUB, "ACTIVE").subOrg(HERE, CLOSED_SUB, "INACTIVE").subOrg(ELSEWHERE, SUB_ELSEWHERE, "ACTIVE");

        store.enrolled("learner-1", HERE);
        store.enrolled("learner-who-left", HERE, "INACTIVE");
        store.response("form-here", "lead-1", "child-of-lead-1");
        store.leadProfile("lead-by-profile-1", HERE);
        // The row of a learner of a sub-organization, as it is written: it names the institute as well.
        store.enrolledInSubOrg("centre-learner-1", HERE, SUB);

        store.enrolled("sub-learner-1", SUB);
        store.response("form-of-sub", "sub-lead-1", null);
        store.leadProfile("sub-lead-by-profile-1", SUB);
        store.enrolled("closed-sub-learner-1", CLOSED_SUB);

        store.enrolled("outsider-1", ELSEWHERE);
        store.response("form-elsewhere", "outsider-lead-1", null);
        store.leadProfile("outsider-by-profile-1", ELSEWHERE);
        store.enrolled("learner-of-another-sub-1", SUB_ELSEWHERE);

        collaborators = Collaborators.of(InvoiceController.class, InstituteAccessValidator.class)
                .without(InvoicePersonGuard.class, InstituteAccessValidator.class)
                .with(RecordInstituteResolver.class, store.records());
        invoices = collaborators.get(InvoiceService.class);
        discounts = collaborators.get(AdminDiscountPermissionService.class);
        // One invoice for each person named, and a preview that shows the first of them.
        when(invoices.createAdminInvoices(any(), any())).thenAnswer(call -> {
            List<AdminInvoicePaymentLinkResponseDTO> made = new ArrayList<>();
            for (String person : call.<AdminCreateInvoiceRequestDTO>getArgument(0).getUserIds()) {
                made.add(AdminInvoicePaymentLinkResponseDTO.builder().invoiceId("invoice-of-" + person)
                        .invoiceNumber("N-" + person).userId(person).status("PENDING_PAYMENT").build());
            }
            return made;
        });
        when(invoices.previewAdminInvoice(any())).thenAnswer(call -> AdminInvoicePreviewResponseDTO.builder()
                .html("<p>Bill to " + call.<AdminCreateInvoiceRequestDTO>getArgument(0).getUserIds().get(0) + "</p>")
                .resolvedValues(List.of()).build());
    }

    @AfterEach
    void stop() {
        services.values().forEach(RuleDeployment::close);
        log.close();
        store.close();
    }

    // ── requests and answers ───────────────────────────────────────────────────────────────

    private record Answer(int status, String body) {
        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
    }

    private static MockHttpServletRequestBuilder invoiceFor(String route, String institute, List<String> people)
            throws Exception {
        return invoiceFor(route, institute, people, Map.of());
    }

    private static MockHttpServletRequestBuilder invoiceFor(String route, String institute, List<String> people,
            Map<String, Object> more) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_ids", people);
        body.put("institute_id", institute);
        body.put("line_items", List.of(Map.of("description", "Fee", "quantity", 1, "unit_price", 100)));
        body.put("currency", "INR");
        body.put("due_date", "2030-01-31T00:00:00");
        body.putAll(more);
        return post(ROUTES + route).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
    }

    private RuleDeployment start(RuleDeployment service) {
        return collaborators.giveTo(service)
                .start(InstituteAccessValidator.class, InvoicePersonGuard.class, InvoiceController.class);
    }

    /** {@code request} as this caller sends it, to a service started with this mode. */
    private Answer send(String mode, SignedInCaller caller, MockHttpServletRequestBuilder request) throws Exception {
        MockMvc service = routes.computeIfAbsent(mode, value -> services.computeIfAbsent(value,
                        started -> start(RuleDeployment.with(Map.of("SECURITY_INVOICE_PERSON_MODE", started))))
                .routes(InvoiceController.class));
        log.clear();
        Mockito.clearInvocations(invoices, discounts);
        MockHttpServletResponse[] response = new MockHttpServletResponse[1];
        statements = store.statementsDuring(
                () -> response[0] = service.perform(caller.send(request)).andReturn().getResponse());
        return new Answer(response[0].getStatus(), response[0].getContentAsString());
    }

    /** The request reached the service behind the route, once and as it was sent, and the answer is the service's. */
    private void assertServed(String route, SignedInCaller caller, List<String> people, Answer answer, String what)
            throws Exception {
        assertEquals(200, answer.status(), what);
        JsonNode body = JSON.readTree(answer.body());
        if ("create".equals(route)) {
            verify(invoices).createAdminInvoices(argThat(sent -> people.equals(sent.getUserIds())), eq(caller.userId()));
            assertEquals(people.size(), body.size(), what);
            for (int n = 0; n < people.size(); n++) {
                assertEquals(String.valueOf(people.get(n)), body.get(n).get("user_id").asText(), what);
                assertEquals("N-" + people.get(n), body.get(n).get("invoice_number").asText(), what);
            }
        } else {
            verify(invoices).previewAdminInvoice(argThat(sent -> people.equals(sent.getUserIds())));
            assertEquals("<p>Bill to " + people.get(0) + "</p>", body.get("html").asText(), what);
        }
        verifyNoMoreInteractions(invoices);
    }

    /** Every mode serves the request with the same answer and writes no line. */
    private void inside(String route, SignedInCaller caller, String institute, List<String> people, int lookups)
            throws Exception {
        Answer first = null;
        for (String mode : MODES) {
            String what = mode + " " + route + " " + people;
            Answer answer = send(mode, caller, invoiceFor(route, institute, people));
            assertServed(route, caller, people, answer, what);
            assertEquals(List.of(), log.all(), what);
            assertEquals("off".equals(mode) ? 0 : lookups, statements, what);
            first = first == null ? answer : first;
            assertEquals(first, answer, what);
        }
    }

    /**
     * off serves the request and looks nobody up. log gives the answer off gives and writes the line.
     * enforce answers 403 in plain words, writes the line, and nothing reaches the service.
     */
    private void outside(String route, SignedInCaller caller, String institute, List<String> people, int outside,
            int of, int lookups) throws Exception {
        String what = route + " " + people;
        // "nobody-1" is on record in no institute; every other person outside the rule is on record elsewhere.
        long nowhere = people.stream().filter("nobody-1"::equals).distinct().count();
        String line = "INFO INVOICE_PERSON_OTHER_INSTITUTE route=" + route + " user=" + caller.userId() + " institute="
                + institute + " people=" + outside + " nowhere=" + nowhere + " of=" + of + " mode=";

        Answer withoutTheRule = send("off", caller, invoiceFor(route, institute, people));
        assertServed(route, caller, people, withoutTheRule, "off " + what);
        assertEquals(List.of(), log.all(), "off " + what);
        assertEquals(0, statements, "off " + what);

        Answer logged = send("log", caller, invoiceFor(route, institute, people));
        assertEquals(withoutTheRule, logged, "log " + what);
        assertServed(route, caller, people, logged, "log " + what);
        assertEquals(List.of(line + "log"), log.all(), "log " + what);
        assertEquals(lookups, statements, "log " + what);

        Answer refused = send("enforce", caller, invoiceFor(route, institute, people));
        assertEquals(403, refused.status(), "enforce " + what);
        assertEquals(REFUSED, refused.sentence(), "enforce " + what);
        assertEquals(List.of(line + "enforce"), log.all(), "enforce " + what);
        assertEquals(lookups, statements, "enforce " + what);
        verifyNoInteractions(invoices);
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── the rule ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("people known in the institute of the request: learners, leads, a lead by profile, with one statement for the list")
    void peopleKnownInTheInstitute() throws Exception {
        for (String route : BOTH_ROUTES) {
            for (String person : KNOWN_HERE) {
                inside(route, STAFF, HERE, List.of(person), 1);
            }
            inside(route, STAFF, HERE, KNOWN_HERE, 1);
        }
    }

    @Test
    @DisplayName("people on record in a sub-organization linked under the institute count as known, by a link of any status")
    void peopleOfALinkedSubOrganization() throws Exception {
        for (String route : BOTH_ROUTES) {
            for (String person : KNOWN_IN_A_SUB_ORGANIZATION) {
                inside(route, STAFF, HERE, List.of(person), 2);
            }
            List<String> everyone = new ArrayList<>(KNOWN_IN_A_SUB_ORGANIZATION);
            everyone.addAll(KNOWN_HERE);
            inside(route, STAFF, HERE, everyone, 2);
        }
    }

    @Test
    @DisplayName("someone of another institute, of a sub-organization of another institute, or on record nowhere is outside the rule")
    void someoneOutside() throws Exception {
        for (String route : BOTH_ROUTES) {
            for (String person : OUTSIDE) {
                // Somebody on record nowhere has no institute a link could be asked about.
                outside(route, STAFF, HERE, List.of(person), 1, 1, "nobody-1".equals(person) ? 1 : 2);
            }
        }
    }

    @Test
    @DisplayName("one person outside has the whole list refused in enforce mode, wherever in the list they are")
    void aListWithSomeoneOutside() throws Exception {
        for (String route : BOTH_ROUTES) {
            outside(route, STAFF, HERE, List.of("learner-1", "outsider-1"), 1, 2, 2);
            outside(route, STAFF, HERE, List.of("outsider-1", "learner-1"), 1, 2, 2);
            outside(route, STAFF, HERE, List.of("learner-1", "sub-learner-1", "nobody-1"), 1, 3, 2);
            List<String> everyone = new ArrayList<>(KNOWN_HERE);
            everyone.addAll(OUTSIDE);
            everyone.addAll(KNOWN_IN_A_SUB_ORGANIZATION);
            outside(route, STAFF, HERE, everyone, OUTSIDE.size(), everyone.size(), 2);
        }
    }

    @Test
    @DisplayName("the link has a direction: for a sub-organization, someone on record in its institute only is outside the rule")
    void forASubOrganizationItself() throws Exception {
        SignedInCaller staffOfSub = SignedInCaller.of("staff-of-sub").with(SUB, "ADMIN").selecting(SUB);
        for (String route : BOTH_ROUTES) {
            inside(route, staffOfSub, SUB, List.of("sub-learner-1", "sub-lead-1", "sub-lead-by-profile-1"), 1);
            outside(route, staffOfSub, SUB, List.of("learner-1"), 1, 1, 2);
            outside(route, staffOfSub, SUB, List.of("sub-learner-1", "lead-by-profile-1", "outsider-1"), 2, 3, 2);
        }
    }

    @Test
    @DisplayName("an entry without text names nobody, and a person named twice is counted once")
    void entriesWithoutTextAndRepeats() throws Exception {
        for (String route : BOTH_ROUTES) {
            inside(route, STAFF, HERE, Arrays.asList("learner-1", "", null, " ", "learner-1"), 1);
            // Nobody named at all: nobody to look up.
            inside(route, STAFF, HERE, Arrays.asList("", " "), 0);
            outside(route, STAFF, HERE, Arrays.asList("learner-1", "", "outsider-1", null, "outsider-1", "nobody-1"), 2, 3, 2);
        }
    }

    @Test
    @DisplayName("the rule is the same for every caller: a platform super admin, and a caller whose ids are not plain")
    void everyCaller() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(ELSEWHERE);
        try (MockedStatic<SuperAdminAuthUtil> allowlist = allowlist(platform.userId())) {
            for (String route : BOTH_ROUTES) {
                inside(route, platform, HERE, List.of("learner-1", "sub-learner-1"), 2);
                outside(route, platform, HERE, List.of("learner-1", "outsider-1"), 1, 2, 2);
            }
        }
        // An id that is not letters, digits, - and _ is written as the word invalid.
        String spaced = "inst of two words";
        SignedInCaller staff = SignedInCaller.of("staff 2").with(spaced, "ADMIN").selecting(spaced);
        store.enrolled("their-learner-1", spaced);
        inside("create", staff, spaced, List.of("their-learner-1"), 1);
        assertEquals(200, send("log", staff, invoiceFor("create", spaced, List.of("learner-1"))).status());
        assertEquals(List.of("INFO INVOICE_PERSON_OTHER_INSTITUTE route=create user=invalid institute=invalid "
                + "people=1 nowhere=0 of=1 mode=log"), log.all());
        store.drop("user_lead_profile");
        assertEquals(200, send("log", staff, invoiceFor("preview", spaced, List.of("learner-1"))).status());
        assertEquals(List.of("WARN INVOICE_PERSON_LOOKUP_FAILED route=preview user=invalid institute=invalid "
                + "of=1 mode=log error=BadSqlGrammarException"), log.all());
    }

    @Test
    @DisplayName("who may ask is decided first: a caller the route refuses anyway is refused by that check, and nobody is looked up")
    void whoMayAskComesFirst() throws Exception {
        SignedInCaller other = SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
        SignedInCaller learner = SignedInCaller.of("learner-1").with(HERE, "STUDENT").selecting(HERE);
        for (String mode : MODES) {
            for (String route : BOTH_ROUTES) {
                Answer answer = send(mode, other, invoiceFor(route, HERE, List.of("outsider-1")));
                assertEquals(403, answer.status(), mode + " " + route);
                assertEquals("Access denied: user does not belong to institute " + HERE, answer.sentence());
                assertEquals(403, send(mode, learner, invoiceFor(route, HERE, List.of("outsider-1"))).status());
                assertEquals(List.of(), log.all(), mode + " " + route);
                assertEquals(0, statements, mode + " " + route);
                verifyNoInteractions(invoices);
            }
            // A discount the caller's role may not give is refused by its own rule, before the people are looked at.
            doThrow(new ForbiddenException("Discounts are turned off for your role")).when(discounts)
                    .requireCanApplyDiscounts(any(), any());
            Answer answer = send(mode, STAFF, invoiceFor("create", HERE, List.of("outsider-1"),
                    Map.of("admin_discount", Map.of("mode", "FLAT", "discount_value", 10, "reason", "Sibling"))));
            assertEquals(403, answer.status(), mode);
            assertEquals("Discounts are turned off for your role", answer.sentence(), mode);
            assertEquals(List.of(), log.all(), mode);
            assertEquals(0, statements, mode);
            verifyNoInteractions(invoices);
            Mockito.reset(discounts);
        }
    }

    @Test
    @DisplayName("a lookup of the people that fails refuses nobody and writes its own line")
    void aFailedLookupOfThePeople() throws Exception {
        List<String> people = List.of("learner-1", "outsider-1");
        assertEquals(403, send("enforce", STAFF, invoiceFor("create", HERE, people)).status());

        store.drop("user_lead_profile");
        for (String route : BOTH_ROUTES) {
            for (String mode : MODES) {
                String what = mode + " " + route;
                assertServed(route, STAFF, people, send(mode, STAFF, invoiceFor(route, HERE, people)), what);
                assertEquals("off".equals(mode) ? List.of() : List.of("WARN INVOICE_PERSON_LOOKUP_FAILED route=" + route
                        + " user=staff-1 institute=inst-here of=2 mode=" + mode + " error=BadSqlGrammarException"),
                        log.all(), what);
            }
        }
    }

    @Test
    @DisplayName("a lookup of the sub-organizations that fails refuses nobody, and is not made when everybody is known directly")
    void aFailedLookupOfTheSubOrganizations() throws Exception {
        store.drop("institute_suborg");
        for (String route : BOTH_ROUTES) {
            inside(route, STAFF, HERE, KNOWN_HERE, 1);
            for (String mode : List.of("log", "enforce")) {
                String what = mode + " " + route;
                List<String> people = List.of("learner-1", "sub-learner-1", "outsider-1");
                assertServed(route, STAFF, people, send(mode, STAFF, invoiceFor(route, HERE, people)), what);
                assertEquals(List.of("WARN INVOICE_PERSON_LOOKUP_FAILED route=" + route
                        + " user=staff-1 institute=inst-here of=3 mode=" + mode + " error=BadSqlGrammarException"),
                        log.all(), what);
            }
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_INVOICE_PERSON_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_INVOICE_PERSON_MODE:log}",
                RuleDeployment.propertyFile().getProperty(InvoicePersonGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_INVOICE_PERSON_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_INVOICE_PERSON_MODE", "off")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_INVOICE_PERSON_MODE", " Enforce ")));
    }

    private void assertStartsWith(String mode, RuleDeployment deployment) {
        log.clear();
        try (RuleDeployment service = start(deployment)) {
            InvoicePersonGuard rule = service.bean(InvoicePersonGuard.class);
            if ("enforce".equals(mode)) {
                assertTrue(rule.enforces());
            } else {
                assertFalse(rule.enforces());
            }
        }
        assertEquals(List.of("INFO A staff-made invoice is for people known in the institute it is made for: "
                + "security.invoice-person.mode=" + mode + "."), log.all());
    }
}
