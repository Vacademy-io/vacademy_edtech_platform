package vacademy.io.auth_service.feature.user.controller;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.service.UserDetailsCacheService;
import vacademy.io.auth_service.feature.user.audit.RoleStatusAuditClient;
import vacademy.io.auth_service.feature.user.audit.RoleStatusAuditSender;
import vacademy.io.auth_service.feature.user.dto.ModifyUserRolesDTO;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.RoleService;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * DELETE /user-roles/remove-user-roles with security.team-writes.mode, through the controller, the
 * real guard and the real role service over an in-memory table: off and log delete the rows, enforce
 * asks for an admin, keeps the rows with status DELETED and makes the entry in the activity log.
 */
class RemoveUserRolesTest {

    private static final String REMOVED = "Roles removed successfully";
    private static final String PERSON = "person";

    private final UserRepository users = mock(UserRepository.class);
    private final RoleStatusAuditSender sender = mock(RoleStatusAuditSender.class);
    private final Cache identities = new ConcurrentMapCacheManager("authUserDetails").getCache("authUserDetails");
    private final User person = new User();
    private InstitutePeople people;
    private RoleService roleService;
    /** The person's rows, and the status each has in the table; a deleted row has none. */
    private final List<UserRole> rows = new ArrayList<>();
    private final Map<String, String> table = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        people = new InstitutePeople();
        people.role("admin", A, "ADMIN");
        people.role("teacher", A, "TEACHER");
        person.setId(PERSON);
        person.setUsername("asha_v");
        when(users.findById(PERSON)).thenReturn(Optional.of(person));
        when(users.findAllById(any())).thenReturn(List.of(person));
        when(people.userRoles.findByUser(person)).thenAnswer(call -> rows.stream()
                .filter(row -> table.containsKey(row.getId())).toList());
        when(people.userRoles.saveAll(any())).thenAnswer(call -> {
            call.<Iterable<UserRole>>getArgument(0).forEach(row -> table.put(row.getId(), row.getStatus()));
            return call.getArgument(0);
        });
        doAnswer(call -> {
            call.<Iterable<UserRole>>getArgument(0).forEach(row -> table.remove(row.getId()));
            return null;
        }).when(people.userRoles).deleteAll(any());
        when(people.userRoles.updateUserRoleStatusByInstituteIdAndUserId(anyString(), anyString(), anyList()))
                .thenAnswer(call -> {
                    List<UserRole> here = rows.stream()
                            .filter(row -> call.getArgument(1).equals(row.getInstituteId())).toList();
                    here.forEach(row -> table.put(row.getId(), call.getArgument(0)));
                    return here.size();
                });

        roleService = new RoleService(people.roleCatalogue, users, people.userRoles, mock(UserService.class),
                mock(UserOperationService.class));
        ConcurrentMapCacheManager caches = mock(ConcurrentMapCacheManager.class);
        when(caches.getCache("authUserDetails")).thenReturn(identities);
        ReflectionTestUtils.setField(roleService, "cacheManager", caches);
        ReflectionTestUtils.setField(roleService, "roleStatusAuditClient", activityLog());
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    /** The real client, its two snapshots read from the table. */
    @SuppressWarnings("unchecked")
    private RoleStatusAuditClient activityLog() {
        TypedQuery<Object[]> query = mock(TypedQuery.class);
        Map<String, Object> asked = new LinkedHashMap<>();
        when(query.setParameter(anyString(), any())).thenAnswer(call -> {
            asked.put(call.getArgument(0), call.getArgument(1));
            return query;
        });
        when(query.getResultList()).thenAnswer(call -> rows.stream()
                .filter(row -> table.containsKey(row.getId()) && row.getInstituteId().equals(asked.get("instituteId"))
                        && ((List<String>) asked.get("userIds")).contains(PERSON))
                .map(row -> new Object[] {row.getId(), PERSON, "Asha Verma", "asha@example.com",
                        row.getRole().getName(), table.get(row.getId())}).toList());
        EntityManager entityManager = mock(EntityManager.class);
        when(entityManager.createQuery(anyString(), eq(Object[].class))).thenReturn(query);
        RoleStatusAuditClient client = new RoleStatusAuditClient(sender);
        ReflectionTestUtils.setField(client, "entityManager", entityManager);
        return client;
    }

    /** One role row of the person, for the guard and in the table. */
    private void holds(String instituteId, String roleName, String status) {
        String id = people.role(PERSON, instituteId, roleName, status);
        Role role = new Role();
        role.setName(roleName);
        UserRole row = new UserRole();
        row.setId(id);
        row.setUser(person);
        row.setRole(role);
        row.setInstituteId(instituteId);
        row.setStatus(status);
        rows.add(row);
        table.put(id, status);
    }

    private void holdsNothing() {
        people.forget(PERSON);
        rows.clear();
        table.clear();
    }

    private String remove(Mode mode, String callerId, String... roles) {
        ModifyUserRolesDTO body = new ModifyUserRolesDTO();
        body.setUserId(PERSON);
        body.setInstituteId(A);
        body.setRoles(List.of(roles));
        RoleController controller = new RoleController(roleService, people.grantGuard(Mode.LOG), people.accessGuard(
                MembershipRuleModes.of(Mode.LOG, Mode.LOG, Mode.LOG, mode, Mode.LOG)),
                mock(ClientAuthenticationService.class));
        return controller.removeUserRoles(body, InstitutePeople.caller(callerId)).getBody();
    }

    private List<String> statuses() {
        return rows.stream().map(row -> table.getOrDefault(row.getId(), "no row")).toList();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> entriesMade() {
        ArgumentCaptor<List<Map<String, Object>>> sent = ArgumentCaptor.forClass(List.class);
        verify(sender).send(sent.capture());
        clearInvocations(sender);
        return sent.getValue();
    }

    private static String line(Mode mode) {
        return "TEAM_WRITE_WOULD_REFUSE route=remove_user_roles user=teacher institute=inst-a reason=admin_needed mode="
                + mode.word();
    }

    @Test
    void theRolesAreAnAdminsToTakeAway() {
        holds(A, "STUDENT", "ACTIVE");
        VacademyException refusal = assertThrows(VacademyException.class,
                () -> remove(Mode.ENFORCE, "teacher", "STUDENT"));
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        assertEquals("Only an admin of this institute can do this", refusal.getMessage());
        assertEquals(List.of("ACTIVE"), statuses());
        assertEquals(List.of(line(Mode.ENFORCE)), people.writeLines());
        verify(sender, never()).send(any());

        people.forgetLines();
        assertEquals(REMOVED, remove(Mode.LOG, "teacher", "STUDENT"));
        assertEquals(List.of("no row"), statuses());
        assertEquals(List.of(line(Mode.LOG)), people.writeLines());

        holdsNothing();
        holds(A, "STUDENT", "ACTIVE");
        people.forgetLines();
        assertEquals(REMOVED, remove(Mode.OFF, "teacher", "STUDENT"));
        assertEquals(List.of("no row"), statuses());
        assertEquals(List.of(), people.writeLines());
        // Neither mode makes an entry in the activity log.
        verify(sender, never()).send(any());
    }

    @Test
    void anAdminsRemovalKeepsTheRowsOnlyWhenEnforced() {
        for (Mode mode : Mode.values()) {
            holdsNothing();
            holds(A, "COUNSELLOR", "ACTIVE");
            holds(A, "COUNSELLOR", "DISABLED");
            holds(A, "COUNSELLOR", "DELETED");
            holds(A, "TEACHER", "ACTIVE");
            holds(B, "COUNSELLOR", "ACTIVE");
            identities.put(UserDetailsCacheService.cacheKey("asha_v", A), "here");
            identities.put(UserDetailsCacheService.cacheKey("asha_v", B), "elsewhere");

            assertEquals(REMOVED, remove(mode, "admin", "COUNSELLOR"));

            String after = mode == Mode.ENFORCE ? "DELETED" : "no row";
            assertEquals(List.of(after, after, after, "ACTIVE", "ACTIVE"), statuses(), mode.word());
            assertNull(identities.get(UserDetailsCacheService.cacheKey("asha_v", A)));
            assertNotNull(identities.get(UserDetailsCacheService.cacheKey("asha_v", B)));
            if (mode != Mode.ENFORCE) {
                verify(sender, never()).send(any());
                continue;
            }
            Map<String, Object> entry = entriesMade().get(0);
            assertEquals(PERSON, entry.get("entity_id"));
            assertEquals("admin", entry.get("actor_id"));
            assertEquals("DELETE", entry.get("action"));
            assertEquals("deleted Asha Verma <asha@example.com> (COUNSELLOR, COUNSELLOR)", entry.get("description"));
            assertEquals(Map.of("roles", List.of(Map.of("role", "COUNSELLOR", "status", "ACTIVE"),
                    Map.of("role", "COUNSELLOR", "status", "DISABLED"))), entry.get("before_payload"));
        }
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void theEntryIsTheOneUpdateRoleStatusMakes() {
        holds(A, "COUNSELLOR", "ACTIVE");
        remove(Mode.ENFORCE, "admin", "COUNSELLOR");
        List<Map<String, Object>> ofRemoval = entriesMade();
        List<String> afterRemoval = statuses();

        holdsNothing();
        holds(A, "COUNSELLOR", "ACTIVE");
        roleService.updateUserRoleStatusByInstituteIdAndUserId("DELETED", A, List.of(PERSON),
                InstitutePeople.caller("admin"));
        assertEquals(entriesMade(), ofRemoval);
        assertEquals(statuses(), afterRemoval);
        assertEquals(List.of("DELETED"), afterRemoval);
    }

    @Test
    void aRoleThePersonDoesNotHoldIsAnsweredTheSameInEveryMode() {
        holds(A, "TEACHER", "ACTIVE");
        for (Mode mode : Mode.values()) {
            assertEquals(REMOVED, remove(mode, "admin", "COUNSELLOR"));
            assertEquals(List.of("ACTIVE"), statuses());
        }
        verify(sender, never()).send(any());
        assertEquals(List.of(), people.writeLines());
    }

    @Test
    void aPlatformSuperAdminRemovesInEveryMode() {
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            for (Mode mode : Mode.values()) {
                holdsNothing();
                holds(A, "TEACHER", "ACTIVE");
                assertEquals(REMOVED, remove(mode, "platform", "TEACHER"));
                assertEquals(List.of(mode == Mode.ENFORCE ? "DELETED" : "no row"), statuses());
            }
            assertEquals(List.of(), people.writeLines());
        });
    }
}
