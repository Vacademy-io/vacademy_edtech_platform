package vacademy.io.auth_service.feature.organization;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vacademy.io.auth_service.feature.organization.controller.OrganizationTeamController;
import vacademy.io.auth_service.feature.organization.controller.OrganizationTeamInternalController;
import vacademy.io.auth_service.feature.organization.entity.OrganizationTeam;
import vacademy.io.auth_service.feature.organization.entity.UserOrganizationTeamMapping;
import vacademy.io.auth_service.feature.organization.repository.OrganizationTeamRepository;
import vacademy.io.auth_service.feature.organization.repository.UserOrganizationTeamMappingRepository;
import vacademy.io.auth_service.feature.organization.service.OrganizationTeamService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.dto.organization.AddMemberRequest;
import vacademy.io.common.auth.dto.organization.CreateTeamRequest;
import vacademy.io.common.auth.dto.organization.UpdateMemberRequest;
import vacademy.io.common.auth.dto.organization.UpdateTeamRequest;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * The writes of organization-team with security.team-writes.mode, through both controllers with the
 * real guard and the real service over in-memory rows: enforced, a rule answers 403 and nothing is
 * stored; in log the answer and the stored rows are those of off, and the line is written.
 */
class TeamWriteRoutesTest {

    private static final String ADMIN_ONLY = "Only an admin of this institute can do this";
    private static final String MEMBERS_ONLY = "Only a member of this institute can be added to its teams";
    private static final String DELETED = "This team has been deleted";
    private static final String TEAM = "team-1";
    private static final String MEMBERSHIP = "membership-1";

    private InstitutePeople people;

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("admin", A, "ADMIN");
        people.role("teacher", A, "TEACHER");
        // ADMIN of a sub-organisation and, by the role it is given with, of the institute above it.
        people.role("sub-org-admin", A, "ADMIN");
        people.role("sub-org-admin", A, "TEACHER");
        // ADMIN elsewhere, not here.
        people.role("teacher-here", B, "ADMIN");
        people.role("teacher-here", A, "TEACHER");
        people.role("colleague", A, "COUNSELLOR");
        people.role("elsewhere", B, "COUNSELLOR");
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    /** One institute's team with one member, the two controllers over it, and what they store. */
    private final class Teams {
        final List<String> stored = new ArrayList<>();
        final OrganizationTeam team = OrganizationTeam.builder().id(TEAM).instituteId(A).name("Sales").build();
        final OrganizationTeamController signedIn;
        final OrganizationTeamInternalController signed;

        Teams(Mode mode) {
            OrganizationTeamRepository teams = mock(OrganizationTeamRepository.class);
            UserOrganizationTeamMappingRepository members = mock(UserOrganizationTeamMappingRepository.class);
            UserOrganizationTeamMapping membership = UserOrganizationTeamMapping.builder().id(MEMBERSHIP).teamId(TEAM)
                    .userId("colleague").build();
            when(teams.findById(TEAM)).thenReturn(Optional.of(team));
            when(teams.save(any())).thenAnswer(call -> {
                OrganizationTeam saved = call.getArgument(0);
                stored.add("team " + saved.getInstituteId() + " " + saved.getName() + " " + saved.getStatus());
                return saved;
            });
            when(members.findById(MEMBERSHIP)).thenReturn(Optional.of(membership));
            when(members.findActiveByTeam(TEAM)).thenReturn(List.of(membership));
            when(members.findActiveByTeamAndUser(any(), any())).thenReturn(Optional.empty());
            when(members.save(any())).thenAnswer(call -> {
                UserOrganizationTeamMapping saved = call.getArgument(0);
                stored.add("member " + saved.getUserId() + " " + saved.getRoleLabel() + " " + saved.getStatus());
                return saved;
            });
            OrganizationTeamService service = new OrganizationTeamService(teams, members);
            UserAccountAccessGuard guard = people.accessGuard(
                    MembershipRuleModes.of(Mode.LOG, Mode.LOG, Mode.LOG, mode, Mode.LOG));
            signedIn = new OrganizationTeamController(service, guard);
            signed = new OrganizationTeamInternalController(service, guard);
        }
    }

    private interface Write {
        ResponseEntity<?> send(Teams teams, CustomUserDetails caller);
    }

    private static AddMemberRequest adding(String userId) {
        AddMemberRequest body = new AddMemberRequest();
        body.setUserId(userId);
        body.setRoleLabel("Lead");
        return body;
    }

    private static CreateTeamRequest newTeam() {
        CreateTeamRequest body = new CreateTeamRequest();
        body.setInstituteId(A);
        body.setName("Support");
        return body;
    }

    private static UpdateTeamRequest newName() {
        UpdateTeamRequest body = new UpdateTeamRequest();
        body.setName("Renamed");
        return body;
    }

    private static UpdateMemberRequest newLabel() {
        UpdateMemberRequest body = new UpdateMemberRequest();
        body.setChangeRoleLabel(true);
        body.setRoleLabel("Head");
        return body;
    }

    /** The six writes, by the word their line names the route by. */
    private static Map<String, Write> writes() {
        Map<String, Write> writes = new LinkedHashMap<>();
        writes.put("create_team", (teams, caller) -> teams.signedIn.createTeam(newTeam(), caller));
        writes.put("update_team", (teams, caller) -> teams.signedIn.updateTeam(TEAM, newName(), caller));
        writes.put("delete_team", (teams, caller) -> teams.signedIn.deleteTeam(TEAM, caller));
        writes.put("add_member", (teams, caller) -> teams.signedIn.addMember(TEAM, adding("teacher"), caller));
        writes.put("update_member", (teams, caller) -> teams.signedIn.updateMember(TEAM, MEMBERSHIP, newLabel(), caller));
        writes.put("remove_member", (teams, caller) -> teams.signedIn.removeMember(TEAM, MEMBERSHIP, caller));
        return writes;
    }

    private static void refused(String sentence, Executable call) {
        VacademyException refusal = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        assertEquals(sentence, refusal.getMessage());
    }

    private static String line(String route, String callerId, String reason, Mode mode) {
        return "TEAM_WRITE_WOULD_REFUSE route=" + route + " user=" + callerId + " institute=inst-a reason=" + reason
                + " mode=" + mode.word();
    }

    /**
     * Off and log answer and store the same, enforce answers 403 and stores nothing; the lines are
     * those of {@code reasons}, in log one for each, enforced only the first.
     */
    private void isRefusedOnlyWhenEnforced(Write write, String route, String callerId, String sentence,
                                           String... reasons) {
        CustomUserDetails caller = callerId.equals("-") ? null : InstitutePeople.caller(callerId);
        people.forgetLines();
        Teams off = new Teams(Mode.OFF);
        Object answer = write.send(off, caller).getBody();
        assertFalse(off.stored.isEmpty(), route);
        assertEquals(List.of(), people.writeLines(), route);

        Teams log = new Teams(Mode.LOG);
        assertEquals(answer, write.send(log, caller).getBody(), route);
        assertEquals(off.stored, log.stored, route);
        assertEquals(Arrays.stream(reasons).map(reason -> line(route, callerId, reason, Mode.LOG)).toList(),
                people.writeLines());

        people.forgetLines();
        Teams enforce = new Teams(Mode.ENFORCE);
        refused(sentence, () -> write.send(enforce, caller));
        assertEquals(List.of(), enforce.stored, route);
        assertEquals(List.of(line(route, callerId, reasons[0], Mode.ENFORCE)), people.writeLines());
    }

    private void passesInEveryMode(Write write, String route, CustomUserDetails caller) {
        people.forgetLines();
        List<String> stored = null;
        for (Mode mode : Mode.values()) {
            Teams teams = new Teams(mode);
            assertEquals(HttpStatus.OK, write.send(teams, caller).getStatusCode(), route);
            assertFalse(teams.stored.isEmpty(), route);
            assertEquals(stored == null ? teams.stored : stored, teams.stored, route);
            stored = teams.stored;
        }
        assertEquals(List.of(), people.writeLines(), route);
    }

    @Test
    void theSixWritesAreAnAdminsOfTheTeamsInstitute() {
        writes().forEach((route, write) -> {
            isRefusedOnlyWhenEnforced(write, route, "teacher", ADMIN_ONLY, "admin_needed");
            isRefusedOnlyWhenEnforced(write, route, "teacher-here", ADMIN_ONLY, "admin_needed");
            passesInEveryMode(write, route, InstitutePeople.caller("admin"));
            passesInEveryMode(write, route, InstitutePeople.caller("sub-org-admin"));
        });
    }

    @Test
    void aPlatformSuperAdminWritesInEveryMode() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            CustomUserDetails platform = InstitutePeople.caller("platform");
            writes().forEach((route, write) -> passesInEveryMode(write, route, platform));
            passesInEveryMode((teams, caller) -> teams.signedIn.addMember(TEAM, adding("elsewhere"), caller),
                    "add_member", platform);
        });
    }

    @Test
    void whoJoinsATeamHoldsALiveRowInItsInstitute() {
        people.role("removed", A, "COUNSELLOR", "DELETED");
        people.role("cancelled", A, "COUNSELLOR", "CANCEL");
        for (String person : List.of("elsewhere", "removed", "cancelled", "nobody")) {
            isRefusedOnlyWhenEnforced((teams, caller) -> teams.signedIn.addMember(TEAM, adding(person), caller),
                    "add_member", "admin", MEMBERS_ONLY, "member_not_here");
            isRefusedOnlyWhenEnforced((teams, caller) -> teams.signed.addMember(TEAM, adding(person), "adder"),
                    "add_member_internal", "-", MEMBERS_ONLY, "member_not_here");
        }
        for (String status : List.of("ACTIVE", "INVITED", "DISABLED", "INACTIVE")) {
            people.forget("person");
            people.role("person", A, "COUNSELLOR", status);
            passesInEveryMode((teams, caller) -> teams.signedIn.addMember(TEAM, adding("person"), caller),
                    "add_member", InstitutePeople.caller("admin"));
            passesInEveryMode((teams, caller) -> teams.signed.addMember(TEAM, adding("person"), "adder"),
                    "add_member_internal", null);
        }
    }

    @Test
    void nobodyJoinsADeletedTeam() {
        Write signedIn = (teams, caller) -> {
            teams.team.setStatus("INACTIVE");
            return teams.signedIn.addMember(TEAM, adding("teacher"), caller);
        };
        Write signed = (teams, caller) -> {
            teams.team.setStatus("INACTIVE");
            return teams.signed.addMember(TEAM, adding("teacher"), null);
        };
        isRefusedOnlyWhenEnforced(signedIn, "add_member", "admin", DELETED, "team_deleted");
        isRefusedOnlyWhenEnforced(signed, "add_member_internal", "-", DELETED, "team_deleted");
        // Each reason has its own line.
        isRefusedOnlyWhenEnforced((teams, caller) -> {
            teams.team.setStatus("INACTIVE");
            return teams.signedIn.addMember(TEAM, adding("elsewhere"), caller);
        }, "add_member", "teacher", ADMIN_ONLY, "admin_needed", "team_deleted", "member_not_here");
    }

    @Test
    void theOtherSignedWritesAnswerInEveryMode() {
        Map<String, Write> signed = new LinkedHashMap<>();
        signed.put("create", (teams, caller) -> teams.signed.createTeam(newTeam(), null));
        signed.put("update", (teams, caller) -> teams.signed.updateTeam(TEAM, newName()));
        signed.put("delete", (teams, caller) -> teams.signed.deleteTeam(TEAM));
        signed.put("update member", (teams, caller) -> teams.signed.updateMember(TEAM, MEMBERSHIP, newLabel()));
        signed.put("remove member", (teams, caller) -> teams.signed.removeMember(TEAM, MEMBERSHIP));
        signed.forEach((route, write) -> passesInEveryMode(write, route, null));
    }

    @Test
    void theStaffKeepReadingTheTeams() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        for (Mode mode : Mode.values()) {
            OrganizationTeamController teams = new Teams(mode).signedIn;
            assertEquals("Sales", teams.getTeam(TEAM, teacher).getBody().getName());
            assertEquals("colleague", teams.listMembers(TEAM, teacher).getBody().get(0).getUserId());
            assertEquals(1, teams.getTeamChart(TEAM, teacher).getBody().size());
        }
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void aFailedReadOfTheRolesLeavesTheWriteToTheRouteInLog() {
        when(people.roleRows.findInstituteRolesByUserId("person")).thenThrow(new IllegalStateException("unavailable"));
        Teams log = new Teams(Mode.LOG);
        log.signedIn.addMember(TEAM, adding("person"), InstitutePeople.caller("admin"));
        log.signed.addMember(TEAM, adding("person"), null);
        assertEquals(List.of("member person Lead ACTIVE", "member person Lead ACTIVE"), log.stored);
        assertEquals(List.of("TEAM_WRITE_CHECK_FAILED route=add_member user=admin error=IllegalStateException mode=log",
                "TEAM_WRITE_CHECK_FAILED route=add_member_internal user=- error=IllegalStateException mode=log"),
                people.writeLines());

        Teams enforce = new Teams(Mode.ENFORCE);
        assertThrows(IllegalStateException.class,
                () -> enforce.signedIn.addMember(TEAM, adding("person"), InstitutePeople.caller("admin")));
        assertThrows(IllegalStateException.class, () -> enforce.signed.addMember(TEAM, adding("person"), null));
        assertEquals(List.of(), enforce.stored);
    }
}
