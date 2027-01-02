package vacademy.io.admin_core_service.features.parent_link;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.Collaborators;
import vacademy.io.admin_core_service.core.security.GuardianChildrenGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.PeopleStore;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.StaffRouteGuard;
import vacademy.io.admin_core_service.features.parent_link.controller.ParentLinkController;
import vacademy.io.admin_core_service.features.parent_link.service.ParentLinkService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * The list of a guardian's children, for each value of security.guardian-children.mode: which
 * children the answer holds and which line is written. Spring wires the controller, the rule, the
 * staff check and the institute check as in the service; the children's records are rows of an
 * in-memory database that the real lookups read; the service that names the children is a mock.
 */
class GuardianChildrenRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ROUTE = "/admin-core-service/parent-link/v1/children";
    private static final List<String> MODES = List.of("off", "log", "enforce");
    private static final String GUARDS_ENFORCE = "SECURITY_INSTITUTE_GUARDS_ENFORCE";

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    private static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "TEACHER").selecting(HERE);
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("staff-9").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);
    private static final SignedInCaller PLATFORM = SignedInCaller.of("platform-1").selecting(HERE);

    private PeopleStore store;
    private Collaborators collaborators;
    private ParentLinkService links;
    /** The children the service names for each guardian. */
    private final Map<String, List<String>> childrenOf = new HashMap<>();
    private final LogLines log = LogLines.of(GuardianChildrenGuard.class);
    private final Map<Map<String, Object>, RuleDeployment> services = new LinkedHashMap<>();
    private final Map<Map<String, Object>, MockMvc> routes = new HashMap<>();
    /** How many statements the lookups of the last request ran. */
    private int statements;

    @BeforeEach
    void setUp() {
        store = new PeopleStore("guardian_children");
        store.form("form-here", HERE).form("form-elsewhere", ELSEWHERE);
        store.enrolled("learner-here-1", HERE);
        store.enrolled("learner-who-left-here", HERE, "INACTIVE");
        store.response("form-here", "somebody", "lead-here-1");
        store.leadProfile("lead-by-profile-here", HERE);
        store.enrolled("learner-of-both", HERE).enrolled("learner-of-both", ELSEWHERE);
        store.enrolled("learner-elsewhere-1", ELSEWHERE);
        store.enrolled("learner-elsewhere-2", ELSEWHERE);
        store.response("form-elsewhere", "lead-elsewhere-1", null);
        // "nowhere-1" and "nowhere-2" are on record in no institute.

        childrenOf.put("guardian-of-here", List.of("learner-here-1", "learner-who-left-here", "lead-here-1",
                "lead-by-profile-here", "learner-of-both"));
        childrenOf.put("guardian-of-two-institutes", List.of("learner-elsewhere-1", "learner-here-1", "nowhere-1",
                "lead-elsewhere-1", "learner-of-both"));
        childrenOf.put("guardian-of-one-here", List.of("learner-here-1"));
        childrenOf.put("guardian-of-one-elsewhere", List.of("learner-elsewhere-1"));
        childrenOf.put("guardian-of-elsewhere", List.of("learner-elsewhere-1", "learner-elsewhere-2", "nowhere-1"));
        childrenOf.put("guardian-of-a-lead-here", List.of("lead-here-1", "learner-elsewhere-1"));
        childrenOf.put("guardian-of-nobody-on-record", List.of("nowhere-1", "nowhere-2"));
        childrenOf.put("guardian-without-children", List.of());

        collaborators = Collaborators.of(ParentLinkController.class, StaffRouteGuard.class, InstituteAccessValidator.class)
                .without(StaffRouteGuard.class, InstituteAccessValidator.class, GuardianChildrenGuard.class)
                .with(RecordInstituteResolver.class, store.records());
        links = collaborators.get(ParentLinkService.class);
        when(links.getChildrenOfParent(any())).thenAnswer(call -> {
            List<String> ids = childrenOf.get(call.<String>getArgument(0));
            if (ids == null) {
                return null;
            }
            List<UserDTO> children = new ArrayList<>();
            for (String id : ids) {
                children.add(UserDTO.builder().id(id).fullName("Child " + id).email(id + "@example.com").build());
            }
            return children;
        });
    }

    @AfterEach
    void stop() {
        services.values().forEach(RuleDeployment::close);
        log.close();
        store.close();
    }

    // ── requests and answers ───────────────────────────────────────────────────────────────

    private record Answer(int status, String body) {
        /** The ids of the children the answer holds, in its order. */
        List<String> children() throws Exception {
            List<String> ids = new ArrayList<>();
            for (JsonNode child : JSON.readTree(body)) {
                ids.add(child.get("id").asText());
            }
            return ids;
        }

        String sentence() throws Exception {
            return JSON.readTree(body).get("ex").asText();
        }
    }

    private RuleDeployment start(RuleDeployment service) {
        return collaborators.giveTo(service).start(InstituteAccessValidator.class, StaffRouteGuard.class,
                GuardianChildrenGuard.class, ParentLinkController.class);
    }

    private Answer send(String mode, SignedInCaller caller, String guardian) throws Exception {
        return send(Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", mode), caller, guardian);
    }

    /** The children of this guardian as this caller asks for them, from a service with these environment variables. */
    private Answer send(Map<String, Object> environment, SignedInCaller caller, String guardian) throws Exception {
        MockMvc service = routes.computeIfAbsent(environment, key -> services
                .computeIfAbsent(key, started -> start(RuleDeployment.with(started))).routes(ParentLinkController.class));
        log.clear();
        Mockito.clearInvocations(links);
        MockHttpServletResponse[] response = new MockHttpServletResponse[1];
        statements = store.statementsDuring(() -> response[0] = service
                .perform(caller.send(get(ROUTE).param("parentUserId", guardian))).andReturn().getResponse());
        return new Answer(response[0].getStatus(), response[0].getContentAsString());
    }

    /** Every mode answers with every child and writes no line. */
    private void everyChild(SignedInCaller caller, String guardian, int lookups) throws Exception {
        Answer first = null;
        for (String mode : MODES) {
            Answer answer = send(mode, caller, guardian);
            assertEquals(200, answer.status(), mode + " " + guardian);
            assertEquals(childrenOf.get(guardian), answer.children(), mode + " " + guardian);
            assertEquals(List.of(), log.all(), mode + " " + guardian);
            assertEquals("off".equals(mode) ? 1 : lookups, statements, mode + " " + guardian);
            first = first == null ? answer : first;
            assertEquals(first, answer, mode + " " + guardian);
        }
    }

    /**
     * off answers with every child and looks none of them up. log gives the answer off gives and
     * writes the line. enforce answers with {@code known} and writes the line.
     */
    private void someChildren(SignedInCaller caller, String institute, String guardian, List<String> known)
            throws Exception {
        List<String> all = childrenOf.get(guardian);
        // "nowhere-1" and "nowhere-2" are on record in no institute; every other child left out is on record elsewhere.
        long nowhere = all.stream().filter(child -> !known.contains(child) && child.startsWith("nowhere-")).count();
        String line = "INFO GUARDIAN_CHILDREN_WOULD_NARROW user=" + caller.userId() + " institute=" + institute
                + " left=" + (all.size() - known.size()) + " nowhere=" + nowhere + " of=" + all.size() + " mode=";

        Answer withoutTheRule = send("off", caller, guardian);
        assertEquals(200, withoutTheRule.status(), "off " + guardian);
        assertEquals(all, withoutTheRule.children(), "off " + guardian);
        assertEquals(List.of(), log.all(), "off " + guardian);
        assertEquals(1, statements, "off: the one statement of the check the route makes before");

        Answer logged = send("log", caller, guardian);
        assertEquals(withoutTheRule, logged, "log " + guardian);
        assertEquals(List.of(line + "log"), log.all(), "log " + guardian);
        assertEquals(2, statements, "log: one statement more, for all the children");

        Answer narrowed = send("enforce", caller, guardian);
        assertEquals(200, narrowed.status(), "enforce " + guardian);
        assertEquals(known, narrowed.children(), "enforce " + guardian);
        assertEquals(List.of(line + "enforce"), log.all(), "enforce " + guardian);
        assertEquals(2, statements, "enforce " + guardian);
        // What is left of a child is all of that child.
        JsonNode first = JSON.readTree(narrowed.body()).get(0);
        assertEquals("Child " + known.get(0), first.get("full_name").asText());
        assertEquals(known.get(0) + "@example.com", first.get("email").asText());
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── the rule ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("children who are all known in the caller's institute: learners, leads, a lead by profile, a learner of two institutes")
    void childrenAllKnownHere() throws Exception {
        everyChild(STAFF, "guardian-of-here", 2);
    }

    @Test
    @DisplayName("children of two institutes: the answer holds those known in the caller's, and one on record nowhere is left out with the others")
    void childrenOfTwoInstitutes() throws Exception {
        someChildren(STAFF, HERE, "guardian-of-two-institutes", List.of("learner-here-1", "learner-of-both"));
        // The same guardian, asked about from the other institute.
        someChildren(STAFF_ELSEWHERE, ELSEWHERE, "guardian-of-two-institutes",
                List.of("learner-elsewhere-1", "lead-elsewhere-1", "learner-of-both"));
    }

    @Test
    @DisplayName("one child alone is not looked up: the answer is the one the route's own check gives")
    void oneChild() throws Exception {
        everyChild(STAFF, "guardian-of-one-here", 1);
        for (String mode : MODES) {
            Answer answer = send(mode, STAFF, "guardian-of-one-elsewhere");
            assertEquals(403, answer.status(), mode);
            assertEquals("Access denied: user does not belong to institute " + ELSEWHERE, answer.sentence(), mode);
            assertEquals(List.of(), log.all(), mode);
            assertEquals(1, statements, mode);
        }
    }

    @Test
    @DisplayName("no child known in the caller's institute: the route decides as its own check says, in every mode")
    void noChildKnownHere() throws Exception {
        for (String mode : MODES) {
            // The route's own check asks for staff of an institute one of the children is enrolled in.
            Answer answer = send(mode, STAFF, "guardian-of-elsewhere");
            assertEquals(403, answer.status(), mode);
            assertEquals("Access denied: user does not belong to institute " + ELSEWHERE, answer.sentence(), mode);
            assertEquals(1, statements, "the children are looked up after that check, not before: " + mode);
            answer = send(mode, STAFF, "guardian-of-nobody-on-record");
            assertEquals(403, answer.status(), mode);
            assertEquals("Access denied: the institute of this record could not be resolved", answer.sentence(), mode);
            assertEquals(1, statements, mode);
            assertEquals(List.of(), log.all(), mode);

            // Where that check only writes its line, the answer holds every child: none is known here.
            Map<String, Object> guardsOff = Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", mode, GUARDS_ENFORCE, "false");
            for (String guardian : List.of("guardian-of-elsewhere", "guardian-of-nobody-on-record")) {
                answer = send(guardsOff, STAFF, guardian);
                assertEquals(200, answer.status(), mode + " " + guardian);
                assertEquals(childrenOf.get(guardian), answer.children(), mode + " " + guardian);
                assertEquals(List.of(), log.all(), mode + " " + guardian);
            }
        }
    }

    @Test
    @DisplayName("a child known here as a lead only counts as known, where the route's own check lets the caller on")
    void aChildKnownHereAsALead() throws Exception {
        String guardian = "guardian-of-a-lead-here";
        // The route's own check goes by enrolments, and the lead has none.
        Answer refused = send("enforce", STAFF, guardian);
        assertEquals(403, refused.status());
        assertEquals("Access denied: user does not belong to institute " + ELSEWHERE, refused.sentence());
        assertEquals(1, statements, "the children are looked up after that check, not before");

        Map<String, Object> enforce = Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", "enforce", GUARDS_ENFORCE, "false");
        Answer narrowed = send(enforce, STAFF, guardian);
        assertEquals(200, narrowed.status());
        assertEquals(List.of("lead-here-1"), narrowed.children());
        assertEquals(List.of("INFO GUARDIAN_CHILDREN_WOULD_NARROW user=staff-1 institute=inst-here left=1 nowhere=0 of=2 mode=enforce"),
                log.all());

        Map<String, Object> logOnly = Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", "log", GUARDS_ENFORCE, "false");
        assertEquals(childrenOf.get(guardian), send(logOnly, STAFF, guardian).children());
        assertEquals(List.of("INFO GUARDIAN_CHILDREN_WOULD_NARROW user=staff-1 institute=inst-here left=1 nowhere=0 of=2 mode=log"),
                log.all());
    }

    @Test
    @DisplayName("a caller with no institute selected gets the answer the route's own check gives, and nobody is looked up")
    void noInstituteSelected() throws Exception {
        String guardian = "guardian-of-two-institutes";
        // Without a selected institute a caller gets this far only where the route's own check writes its line.
        Map<String, Object> enforce = Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", "enforce", GUARDS_ENFORCE, "false");
        Answer answer = send(enforce, STAFF.selecting(null), guardian);
        assertEquals(200, answer.status());
        assertEquals(childrenOf.get(guardian), answer.children());
        assertEquals(List.of(), log.all());
        assertEquals(1, statements, "the one statement of the check the route makes before");

        // The same service leaves children out for the same person with the institute selected.
        answer = send(enforce, STAFF, guardian);
        assertEquals(List.of("learner-here-1", "learner-of-both"), answer.children());
        assertEquals(2, statements);
    }

    @Test
    @DisplayName("an id that is not letters, digits, - and _ is written to the lines as the word invalid")
    void idsInTheLines() throws Exception {
        String spaced = "inst of two words";
        SignedInCaller staff = SignedInCaller.of("staff 3").with(spaced, "TEACHER").selecting(spaced);
        store.enrolled("their-learner-1", spaced);
        childrenOf.put("guardian-of-theirs", List.of("their-learner-1", "learner-elsewhere-1"));

        assertEquals(childrenOf.get("guardian-of-theirs"), send("log", staff, "guardian-of-theirs").children());
        assertEquals(List.of("INFO GUARDIAN_CHILDREN_WOULD_NARROW user=invalid institute=invalid left=1 nowhere=0 of=2 mode=log"),
                log.all());
        assertEquals(List.of("their-learner-1"), send("enforce", staff, "guardian-of-theirs").children());

        store.drop("user_lead_profile");
        assertEquals(childrenOf.get("guardian-of-theirs"), send("enforce", staff, "guardian-of-theirs").children());
        assertEquals(List.of("WARN GUARDIAN_CHILDREN_LOOKUP_FAILED user=invalid institute=invalid of=2 mode=enforce "
                + "error=BadSqlGrammarException"), log.all());
    }

    @Test
    @DisplayName("a platform super admin gets every child, and none is looked up for them")
    void aPlatformSuperAdmin() throws Exception {
        // With the same children an ordinary caller gets two of the five in enforce mode.
        assertEquals(2, send("enforce", STAFF, "guardian-of-two-institutes").children().size());
        try (MockedStatic<SuperAdminAuthUtil> allowlist = allowlist(PLATFORM.userId())) {
            for (String guardian : List.of("guardian-of-two-institutes", "guardian-of-elsewhere")) {
                everyChild(PLATFORM, guardian, 1);
            }
            // The allowlist names one person: everyone else is answered as any other caller.
            assertEquals(2, send("enforce", STAFF, "guardian-of-two-institutes").children().size());
        }
    }

    @Test
    @DisplayName("no children, or no list at all, is answered as it is and nobody is looked up")
    void noChildren() throws Exception {
        for (String mode : MODES) {
            Answer answer = send(mode, STAFF, "guardian-without-children");
            assertEquals(new Answer(200, "[]"), answer, mode);
            assertEquals(0, statements, mode);
            answer = send(mode, STAFF, "guardian-nobody-has");
            assertEquals(new Answer(200, ""), answer, mode);
            assertEquals(0, statements, mode);
            assertEquals(List.of(), log.all(), mode);
        }
    }

    @Test
    @DisplayName("who may ask is decided first: a learner is refused before the children are read")
    void whoMayAskComesFirst() throws Exception {
        SignedInCaller learner = SignedInCaller.of("learner-here-1").with(HERE, "STUDENT").selecting(HERE);
        for (String mode : MODES) {
            Answer answer = send(mode, learner, "guardian-of-two-institutes");
            assertEquals(403, answer.status(), mode);
            assertEquals("Access denied: staff role required", answer.sentence(), mode);
            verifyNoInteractions(links);
            assertEquals(0, statements, mode);
            assertEquals(List.of(), log.all(), mode);
        }
    }

    @Test
    @DisplayName("a lookup that fails leaves nobody out and writes its own line")
    void aFailedLookup() throws Exception {
        String guardian = "guardian-of-two-institutes";
        assertEquals(2, send("enforce", STAFF, guardian).children().size());

        // The lookup of the children reads this table; the check the route makes before does not.
        store.drop("user_lead_profile");
        for (String mode : MODES) {
            Answer answer = send(mode, STAFF, guardian);
            assertEquals(200, answer.status(), mode);
            assertEquals(childrenOf.get(guardian), answer.children(), mode);
            assertEquals("off".equals(mode) ? List.of() : List.of("WARN GUARDIAN_CHILDREN_LOOKUP_FAILED user=staff-1 "
                    + "institute=inst-here of=5 mode=" + mode + " error=BadSqlGrammarException"), log.all(), mode);
            verify(links).getChildrenOfParent(guardian);
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_GUARDIAN_CHILDREN_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_GUARDIAN_CHILDREN_MODE:log}",
                RuleDeployment.propertyFile().getProperty(GuardianChildrenGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", "off")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_GUARDIAN_CHILDREN_MODE", " Enforce ")));
    }

    private void assertStartsWith(String mode, RuleDeployment deployment) {
        log.clear();
        try (RuleDeployment service = start(deployment)) {
            GuardianChildrenGuard rule = service.bean(GuardianChildrenGuard.class);
            if ("enforce".equals(mode)) {
                assertTrue(rule.enforces());
            } else {
                assertFalse(rule.enforces());
            }
        }
        assertEquals(List.of("INFO A guardian's children are listed for the institute the caller works in: "
                + "security.guardian-children.mode=" + mode + "."), log.all());
    }
}
