package vacademy.io.admin_core_service.features.enroll_invite;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.Outcome;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteSubOrgGuard;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.ELSEWHERE;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.HERE;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.MODES;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.STAFF;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.invite;

/**
 * {@code POST /v1/enroll-invite} for each value of security.invite-sub-org.mode: the
 * sub-organisation a body gives a new invite is one of the invite's institute. What is answered,
 * what is stored and which line is written; and that an update leaves the sub-organisation an
 * invite has.
 */
class InviteSubOrgRouteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String REFUSED = "Access denied: this sub-organisation is not one of the invite's institute";
    private static final String BRANCH = "branch-1";
    private static final String BRANCH_ELSEWHERE = "branch-of-elsewhere";

    private static InviteRoutes routes;

    @BeforeAll
    static void start() {
        routes = new InviteRoutes("SECURITY_INVITE_SUB_ORG_MODE");
    }

    @AfterAll
    static void stop() {
        routes.close();
    }

    /** No invite is stored; each of the two institutes has one sub-organisation. */
    @BeforeEach
    void rowsAsEveryRequestFindsThem() {
        routes.startAgain();
        routes.link(HERE, BRANCH);
        routes.link(ELSEWHERE, BRANCH_ELSEWHERE);
    }

    private Outcome create(String mode, SignedInCaller caller, EnrollInviteDTO body) {
        rowsAsEveryRequestFindsThem();
        return routes.create(mode, caller, body);
    }

    private static String stored(String institute, String subOrganisation) {
        return "generated-1 institute=" + institute + " sub_org=" + subOrganisation + " name=New";
    }

    private static String line(String user, String institute, String mode) {
        return "WARN INVITE_SUB_ORG_OTHER_INSTITUTE route=create user=" + user + " institute=" + institute
                + " invite=- mode=" + mode;
    }

    /** Created as the body says, with the answer of the route, and the rule has written nothing. */
    private static void assertCreated(Outcome created, String institute, String subOrganisation, String about) {
        assertEquals(200, created.status(), about);
        assertEquals("generated-1", created.body(), about);
        assertEquals(List.of(stored(institute, subOrganisation)), created.invites(), about);
        assertEquals(1, created.transactionsBegun(), about);
    }

    // ── a sub-organisation of the institute, of another institute, and none ───────────────

    @Test
    @DisplayName("a sub-organisation of the invite's institute: created in every mode, no line, one lookup")
    void aSubOrganisationOfTheInvitesInstitute() {
        for (String mode : MODES) {
            Outcome created = create(mode, STAFF, invite(HERE, BRANCH));
            assertCreated(created, HERE, "'branch-1'", mode);
            assertEquals(List.of(), created.lines(), mode);
            assertEquals("off".equals(mode) ? 0 : 1, created.lookups(), mode);
        }
    }

    @Test
    @DisplayName("a sub-organisation of another institute, or an id that is none: off and log create the invite, log "
            + "writes the line, enforce answers 403 and stores nothing")
    void aSubOrganisationOfAnotherInstitute() throws Exception {
        for (String sent : List.of(BRANCH_ELSEWHERE, ELSEWHERE, HERE, "an-id-of-nothing")) {
            Outcome off = create("off", STAFF, invite(HERE, sent));
            assertCreated(off, HERE, "'" + sent + "'", sent);
            assertEquals(List.of(), off.lines(), sent);
            assertEquals(0, off.lookups(), sent);

            Outcome logged = create("log", STAFF, invite(HERE, sent));
            assertCreated(logged, HERE, "'" + sent + "'", sent);
            assertEquals(List.of(line("staff-1", HERE, "log")), logged.lines(), sent);
            assertEquals(1, logged.lookups(), sent);
            assertEquals(1, logged.activityRows().size(), sent);

            Outcome refused = create("enforce", STAFF, invite(HERE, sent));
            assertEquals(403, refused.status(), sent);
            assertEquals(REFUSED, JSON.readTree(refused.body()).get("ex").asText(), sent);
            assertEquals(List.of(line("staff-1", HERE, "enforce")), refused.lines(), sent);
            assertEquals(List.of(), refused.invites(), sent);
            assertEquals(0, refused.transactionsBegun(), sent);
            assertEquals(0, refused.callsToTheInviteStore(), sent);
            assertEquals(List.of(), refused.activityRows(), sent);
        }
    }

    @Test
    @DisplayName("no sub-organisation, an empty one or a blank one: created as sent in every mode, and nothing is looked up")
    void noSubOrganisation() {
        for (String mode : MODES) {
            for (String sent : Arrays.asList(null, "", "  ")) {
                Outcome created = create(mode, STAFF, invite(HERE, sent));
                assertCreated(created, HERE, sent == null ? "null" : "'" + sent + "'", mode);
                assertEquals(List.of(), created.lines(), mode);
                assertEquals(0, created.lookups(), mode);
            }
        }
    }

    @Test
    @DisplayName("the institute is the one the body names: a sub-organisation of the caller's own institute in an "
            + "invite for another one is outside the rule")
    void theInstituteIsTheOneTheBodyNames() {
        assertEquals(List.of(line("staff-1", ELSEWHERE, "log")), create("log", STAFF, invite(ELSEWHERE, BRANCH)).lines());
        assertEquals(403, create("enforce", STAFF, invite(ELSEWHERE, BRANCH)).status());

        Outcome own = create("enforce", STAFF, invite(ELSEWHERE, BRANCH_ELSEWHERE));
        assertCreated(own, ELSEWHERE, "'branch-of-elsewhere'", "enforce");
        assertEquals(List.of(), own.lines());
    }

    @Test
    @DisplayName("a sub-organisation in a body that names no institute is outside the rule, and nothing is looked up")
    void aSubOrganisationWithoutAnInstitute() {
        for (String institute : Arrays.asList(null, "", " ")) {
            Outcome off = create("off", STAFF, invite(institute, BRANCH));
            assertEquals(200, off.status());
            assertEquals(List.of(), off.lines());

            Outcome logged = create("log", STAFF, invite(institute, BRANCH));
            assertEquals(off.status(), logged.status());
            assertEquals(off.invites(), logged.invites());
            assertEquals(List.of(line("staff-1", "-", "log")), logged.lines());
            assertEquals(0, logged.lookups());

            Outcome refused = create("enforce", STAFF, invite(institute, BRANCH));
            assertEquals(403, refused.status());
            assertEquals(List.of(), refused.invites());
            assertEquals(0, refused.lookups());
        }
    }

    // ── the line ───────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the line names no person when the request has none, and writes an id as a log line writes ids")
    void whatTheLineSays() {
        assertEquals(List.of(line("-", HERE, "log")), create("log", null, invite(HERE, BRANCH_ELSEWHERE)).lines());
        assertEquals(List.of(line("-", HERE, "enforce")), create("enforce", null, invite(HERE, BRANCH_ELSEWHERE)).lines());
        assertEquals(List.of(line("staff-1", "invalid", "log")),
                create("log", STAFF, invite("inst here\nINVITE_SUB_ORG_OTHER_INSTITUTE route=x", BRANCH)).lines());
    }

    // ── a lookup that fails, and where the rule asks ───────────────────────────────────────

    @Test
    @DisplayName("a lookup that fails refuses nobody: the invite is created as with the rule off, and the line names the error")
    void aLookupThatFails() {
        Outcome off = create("off", STAFF, invite(HERE, BRANCH_ELSEWHERE));
        assertCreated(off, HERE, "'branch-of-elsewhere'", "off");
        for (String mode : List.of("log", "enforce")) {
            rowsAsEveryRequestFindsThem();
            routes.lookupFailsWith(new DataAccessResourceFailureException("down"));
            Outcome created = routes.create(mode, STAFF, invite(HERE, BRANCH_ELSEWHERE));
            assertEquals(off.status(), created.status(), mode);
            assertEquals(off.body(), created.body(), mode);
            assertEquals(off.invites(), created.invites(), mode);
            assertEquals(1, created.lookups(), mode);
            assertEquals(List.of("WARN INVITE_SUB_ORG_LOOKUP_FAILED route=create mode=" + mode
                    + " error=DataAccessResourceFailureException"), created.lines(), mode);
        }
    }

    @Test
    @DisplayName("the rule asks before the request has begun a transaction; the invite is stored inside the one the "
            + "service begins, with the activity log advice around the route")
    void theRuleAsksBeforeATransactionBegins() {
        for (String mode : List.of("log", "enforce")) {
            Outcome created = create(mode, STAFF, invite(HERE, BRANCH));
            assertEquals(List.of(false), created.openAtLookup(), mode);
            assertEquals(List.of(0), created.begunBeforeLookup(), mode);
            // Stored once, and once more with its short link.
            assertEquals(List.of(true, true), created.openAtStore(), mode);
            assertEquals(1, created.transactionsBegun(), mode);
            assertEquals(1, created.activityRows().size(), mode);
            assertEquals("CREATE", created.activityRows().get(0).getAction(), mode);
            assertEquals("generated-1", created.activityRows().get(0).getEntityId(), mode);
        }
    }

    // ── an update ──────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("an update leaves the sub-organisation the invite has, whatever its body says, and the rule is not asked")
    void anUpdateLeavesTheSubOrganisationTheInviteHas() {
        for (String mode : MODES) {
            for (String before : Arrays.asList(BRANCH, null)) {
                for (String sent : Arrays.asList(BRANCH_ELSEWHERE, BRANCH, null, "")) {
                    rowsAsEveryRequestFindsThem();
                    EnrollInvite stored = new EnrollInvite();
                    stored.setId("invite-1");
                    stored.setInstituteId(HERE);
                    stored.setName("Stored");
                    stored.setSubOrgId(before);
                    routes.holds(stored);
                    EnrollInviteDTO body = invite(HERE, sent);
                    body.setId("invite-1");
                    body.setName("Edited");

                    Outcome updated = routes.update(mode, STAFF, body);
                    String about = mode + " " + before + " " + sent;
                    assertEquals(200, updated.status(), about);
                    assertEquals(List.of("invite-1 institute=inst-here sub_org=" + (before == null ? "null" : "'branch-1'")
                            + " name=Edited"), updated.invites(), about);
                    assertEquals(0, updated.lookups(), about);
                    assertEquals(List.of(), updated.lines(), about);
                }
            }
        }
    }

    // ── the switch ─────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the switch is log unless SECURITY_INVITE_SUB_ORG_MODE says off or enforce, and startup names it")
    void theSwitch() {
        assertEquals("${SECURITY_INVITE_SUB_ORG_MODE:log}",
                RuleDeployment.propertyFile().getProperty(InviteSubOrgGuard.PROPERTY));
        assertStartsWith("log", RuleDeployment.withoutSettings());
        assertStartsWith("log", RuleDeployment.with(Map.of()));
        for (String value : List.of("", "log", "on", "true", "enforced")) {
            assertStartsWith("log", RuleDeployment.with(Map.of("SECURITY_INVITE_SUB_ORG_MODE", value)));
        }
        assertStartsWith("off", RuleDeployment.with(Map.of("SECURITY_INVITE_SUB_ORG_MODE", "off")));
        assertStartsWith("enforce", RuleDeployment.with(Map.of("SECURITY_INVITE_SUB_ORG_MODE", " Enforce ")));
    }

    private static void assertStartsWith(String mode, RuleDeployment deployment) {
        try (LogLines log = LogLines.of(InviteSubOrgGuard.class);
             RuleDeployment service = deployment.given(mock(InstituteSubOrgRepository.class)).start(InviteSubOrgGuard.class)) {
            assertEquals(List.of("INFO The sub-organisation a new invite is given is one of the invite's institute: "
                    + "security.invite-sub-org.mode=" + mode + "."), log.all());
        }
    }
}
