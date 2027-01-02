package vacademy.io.admin_core_service.features.suborg.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.faculty.dto.SubOrgAccessRow;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.suborg.entity.SubOrgGrantedRole;
import vacademy.io.admin_core_service.features.suborg.entity.SubOrgPausedRole;
import vacademy.io.admin_core_service.features.suborg.repository.SubOrgGrantedRoleRepository;
import vacademy.io.admin_core_service.features.suborg.repository.SubOrgPausedRoleRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A sub-org member's role at the parent institute starts and stops with their sub-org access. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SubOrgRoleAccessServiceTest {

    private static final String INSTITUTE = "inst";
    private static final String BRANCH = "branch";
    private static final String PARTNER = "partner";
    private static final LocalDateTime JOINED = LocalDateTime.of(2026, 6, 1, 10, 0);

    @Mock private FacultySubjectPackageSessionMappingRepository rows;
    @Mock private InstituteSubOrgRepository links;
    @Mock private SubOrgPausedRoleRepository pausedRoles;
    @Mock private SubOrgGrantedRoleRepository grantedRoles;
    @Mock private AuthService auth;

    private SubOrgRoleAccessService service;

    @BeforeEach
    void setUp() {
        service = new SubOrgRoleAccessService(rows, links, pausedRoles, grantedRoles, auth,
                mock(PlatformTransactionManager.class));
        when(links.findBySuborgId(BRANCH)).thenReturn(List.of(
                InstituteSubOrg.builder().instituteId(INSTITUTE).suborgId(BRANCH).status("ACTIVE").build()));
        when(auth.getActiveUserIdsByRoles(INSTITUTE, List.of("ADMIN"))).thenReturn(List.of("owner", PARTNER));
    }

    private record Row(String getUserId, String getSubOrgId, String getStatus, String getUserType,
                       String getTypeId, String getName, Timestamp getCreatedAt) implements SubOrgAccessRow {
    }

    private void access(Row... held) {
        when(rows.findSubOrgAccessRowsUnderInstitute(anyCollection(), eq(INSTITUTE)))
                .thenReturn(new ArrayList<>(Arrays.asList(held)));
    }

    private static Row row(String user, String status, String type, String typeId, String name) {
        return new Row(user, BRANCH, status, type, typeId, name, Timestamp.valueOf(JOINED));
    }

    private static Map<String, String> role(String institute, String id, String name, String status, LocalDateTime since) {
        Map<String, String> m = new HashMap<>();
        m.put("institute_id", institute);
        m.put("role_id", id);
        m.put("role_name", name);
        m.put("status", status);
        m.put("created_at", since == null ? null : since.toString());
        return m;
    }

    @SafeVarargs
    private void roles(String user, Map<String, String>... held) {
        when(auth.getRoleMembershipsStrict(user)).thenReturn(List.of(held));
    }

    private SubOrgRoleAccessService.Outcome end(String... users) {
        return service.accessEnded(INSTITUTE, BRANCH, List.of(users), "REMOVED");
    }

    @Test
    @DisplayName("a removed partner admin loses the ADMIN role that came with the partnership, and only that")
    void removedPartnerAdmin() {
        access(row(PARTNER, "INACTIVE", "ROOT_ADMIN", null, "Asha"));
        roles(PARTNER, role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED.minusSeconds(3)),
                role(INSTITUTE, "r2", "STUDENT", "ACTIVE", JOINED),
                role("elsewhere", "r1", "ADMIN", "ACTIVE", JOINED));

        assertEquals(List.of("ADMIN"), end(PARTNER).paused().get(PARTNER));

        verify(auth).updateRoleStatusForRoles(INSTITUTE, PARTNER, List.of("ADMIN"), "DISABLED");
    }

    @Test
    @DisplayName("nothing changes while another sub-org or course still narrows the person")
    void stillNarrowed() {
        access(row(PARTNER, "INACTIVE", "ROOT_ADMIN", null, "Asha"),
                new Row(PARTNER, "other-branch", "ACTIVE", "ROOT_ADMIN", null, "Asha", Timestamp.valueOf(JOINED)));

        assertEquals(Map.of(), end(PARTNER).paused());

        verify(auth, never()).updateRoleStatusForRoles(any(), any(), any(), any());
    }

    @Test
    @DisplayName("head-office staff who were assigned a sub-org keep their role, and the caller is told")
    void assignedStaff() {
        access(row("manager", "INACTIVE", "ROLE", null, null));
        roles("manager", role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED));

        SubOrgRoleAccessService.Outcome outcome = end("manager");

        assertEquals(Map.of(), outcome.paused());
        assertEquals(List.of("ADMIN"), outcome.kept().get("manager"));
        verify(auth, never()).updateRoleStatusForRoles(any(), any(), any(), any());
    }

    @Test
    @DisplayName("an owner who opened a branch with their own account an hour after signing up stays ADMIN")
    void ownerWithABranch() {
        access(row("owner", "INACTIVE", "ROOT_ADMIN", null, "Owner"));
        roles("owner", role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED.minusMinutes(80)));

        assertEquals(Map.of(), end("owner").paused());
    }

    @Test
    @DisplayName("the only ADMIN of an institute is never paused")
    void onlyAdmin() {
        when(auth.getActiveUserIdsByRoles(INSTITUTE, List.of("ADMIN"))).thenReturn(List.of(PARTNER));
        access(row(PARTNER, "INACTIVE", "ROOT_ADMIN", null, "Asha"));
        roles(PARTNER, role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED));

        SubOrgRoleAccessService.Outcome outcome = end(PARTNER);

        assertEquals(Map.of(), outcome.paused());
        assertEquals(List.of("ADMIN"), outcome.kept().get(PARTNER));
    }

    @Test
    @DisplayName("a team member's custom role is matched by its id, or by when it was given")
    void teamMember() {
        access(row("byId", "INACTIVE", "ROLE", "r7", "Ravi"), row("byTime", "INACTIVE", "ROLE", null, "Mina"));
        roles("byId", role(INSTITUTE, "r7", "Front Desk", "ACTIVE", JOINED.plusMonths(2)),
                role(INSTITUTE, "r8", "Accountant", "ACTIVE", JOINED.minusMonths(2)));
        roles("byTime", role(INSTITUTE, "r9", "Counsellor", "INVITED", JOINED.minusHours(5)));

        SubOrgRoleAccessService.Outcome outcome = end("byId", "byTime");

        assertEquals(List.of("Front Desk"), outcome.paused().get("byId"));
        assertEquals(List.of("Accountant"), outcome.kept().get("byId"));
        assertEquals(List.of("Counsellor"), outcome.paused().get("byTime"));
    }

    @Test
    @DisplayName("a custom role they held long before joining the team as that role stays")
    void sameRoleHeldBefore() {
        access(row("staff", "INACTIVE", "ROLE", "r7", "Ravi"));
        roles("staff", role(INSTITUTE, "r7", "Front Desk", "ACTIVE", JOINED.minusMonths(2)));

        assertEquals(List.of("Front Desk"), end("staff").kept().get("staff"));
    }

    @Test
    @DisplayName("a role given on joining the team again later is known by its record")
    void roleGivenLater() {
        access(row(PARTNER, "INACTIVE", "ROLE", "r7", "Asha"));
        roles(PARTNER, role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED.plusMonths(2)));
        assertEquals(List.of("ADMIN"), end(PARTNER).kept().get(PARTNER));

        SubOrgGrantedRole given = new SubOrgGrantedRole();
        given.setRoleName("ADMIN");
        when(grantedRoles.findByUserIdAndInstituteId(PARTNER, INSTITUTE)).thenReturn(List.of(given));
        assertEquals(List.of("ADMIN"), end(PARTNER).paused().get(PARTNER));
    }

    @Test
    @DisplayName("an admin from before the branch is head office; a missing date is no proof of that")
    void adminBefore() {
        access(row("owner", "ACTIVE", "ROOT_ADMIN", null, "Owner"));
        roles("owner", role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED.minusDays(300)));
        assertEquals(true, service.wasAdminBefore(INSTITUTE, "owner"));
        roles("owner", role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED.minusSeconds(5)));
        assertEquals(false, service.wasAdminBefore(INSTITUTE, "owner"));
        roles("owner", role(INSTITUTE, "r1", "ADMIN", "ACTIVE", null));
        assertEquals(false, service.wasAdminBefore(INSTITUTE, "owner"));
    }

    @Test
    @DisplayName("when auth cannot be told, the call fails and roles already paused are given back")
    void authFails() {
        access(row(PARTNER, "INACTIVE", "ADMIN", null, "Asha"), row("second", "INACTIVE", "ADMIN", null, "Bela"));
        roles(PARTNER, role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED));
        roles("second", role(INSTITUTE, "r1", "ADMIN", "ACTIVE", JOINED));
        when(auth.updateRoleStatusForRoles(INSTITUTE, "second", List.of("ADMIN"), "DISABLED"))
                .thenThrow(new VacademyException("auth is down"));

        assertThrows(VacademyException.class, () -> end(PARTNER, "second"));

        verify(auth).updateRoleStatusForRoles(INSTITUTE, PARTNER, List.of("ADMIN"), "ACTIVE");
        verify(pausedRoles, never()).saveAllAndFlush(any());
    }

    private SubOrgPausedRole paused(String user, String subOrg, String role) {
        SubOrgPausedRole p = new SubOrgPausedRole();
        p.setUserId(user);
        p.setInstituteId(INSTITUTE);
        p.setSubOrgId(subOrg);
        p.setRoleName(role);
        when(pausedRoles.findByUserIdInAndInstituteIdAndRestoredAtIsNull(anyCollection(), eq(INSTITUTE)))
                .thenReturn(List.of(p));
        return p;
    }

    @Test
    @DisplayName("giving the access back gives the paused role back")
    void restored() {
        SubOrgPausedRole record = paused(PARTNER, BRANCH, "ADMIN");
        access(row(PARTNER, "ACTIVE", "ROOT_ADMIN", null, "Asha"));

        service.accessGranted(BRANCH, List.of(PARTNER), null, true);

        verify(auth).updateRoleStatusForRoles(INSTITUTE, PARTNER, List.of("ADMIN"), "ACTIVE");
        assertNotNull(record.getRestoredAt());
    }

    @Test
    @DisplayName("a former admin re-added with a smaller role does not get ADMIN back")
    void smallerRole() {
        paused(PARTNER, BRANCH, "ADMIN");
        access(row(PARTNER, "ACTIVE", "ROLE", "r7", "Asha"));

        service.accessGranted(BRANCH, List.of(PARTNER), List.of("Front Desk"), false);

        verify(auth, never()).updateRoleStatusForRoles(any(), any(), any(), any());
    }

    @Test
    @DisplayName("a role never comes back to someone with no access row to narrow it")
    void noRowNoRole() {
        SubOrgPausedRole record = paused(PARTNER, BRANCH, "ADMIN");
        access(row(PARTNER, "INACTIVE", "ROOT_ADMIN", null, "Asha"));

        service.accessGranted(BRANCH, List.of(PARTNER), null, true);

        verify(auth, never()).updateRoleStatusForRoles(anyString(), anyString(), any(), anyString());
        assertNull(record.getRestoredAt());
    }
}
