package vacademy.io.auth_service.feature.user.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.mockito.MockedStatic;
import org.mockito.invocation.InvocationOnMock;
import org.slf4j.LoggerFactory;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.RoleRowTime;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.UserRoleRow;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * The people of a few institutes for the tests of the staged membership rules: their role rows
 * (institute, role, status, when created), the role catalogue, the two guards built over them in
 * a chosen mode, and the lines {@link MembershipRuleModes} writes.
 */
public final class InstitutePeople implements AutoCloseable {

    public static final String A = "inst-a";
    public static final String B = "inst-b";
    public static final String C = "inst-c";

    public final UserInstituteRoleRepository roleRows = mock(UserInstituteRoleRepository.class);
    public final UserRoleRepository userRoles = mock(UserRoleRepository.class);
    public final RoleRepository roleCatalogue = mock(RoleRepository.class);

    private final Map<String, List<Row>> rowsByUser = new LinkedHashMap<>();
    private final Map<String, Row> rowsById = new LinkedHashMap<>();
    private final List<Role> roles = new ArrayList<>();
    private final Logger modesLog = (Logger) LoggerFactory.getLogger(MembershipRuleModes.class);
    private final ListAppender<ILoggingEvent> written = new ListAppender<>();
    private LocalDateTime nextRowTime = LocalDateTime.of(2024, 1, 1, 9, 0);

    private static final class Row implements UserRoleRow, RoleRowTime {
        private final String id;
        private final String userId;
        private final String instituteId;
        private final String roleName;
        private final String status;
        private final LocalDateTime createdAt;

        Row(String id, String userId, String instituteId, String roleName, String status, LocalDateTime createdAt) {
            this.id = id;
            this.userId = userId;
            this.instituteId = instituteId;
            this.roleName = roleName;
            this.status = status;
            this.createdAt = createdAt;
        }

        public String getId() { return id; }
        public String getUserId() { return userId; }
        public String getInstituteId() { return instituteId; }
        public String getRoleName() { return roleName; }
        public String getStatus() { return status; }
        public LocalDateTime getCreatedAt() { return createdAt; }

        UserRole entity() {
            Role role = new Role();
            role.setName(roleName);
            User user = new User();
            user.setId(userId);
            UserRole row = new UserRole();
            row.setId(id);
            row.setUser(user);
            row.setRole(role);
            row.setInstituteId(instituteId);
            row.setStatus(status);
            return row;
        }
    }

    public InstitutePeople() {
        when(roleRows.findInstituteRolesByUserId(anyString()))
                .thenAnswer(call -> new ArrayList<>(rowsOf(call.getArgument(0, String.class))));
        when(roleRows.findInstituteRolesByUserIds(any())).thenAnswer(call -> {
            List<UserRoleRow> found = new ArrayList<>();
            idsAsked(call).forEach(id -> found.addAll(rowsOf(id)));
            return found;
        });
        when(roleRows.findRowsByIds(any())).thenAnswer(call -> idsAsked(call).stream()
                .filter(rowsById::containsKey).map(id -> (UserRoleRow) rowsById.get(id)).toList());
        // As the query does: every row of these people that names an institute, whatever its status.
        when(roleRows.findRoleRowTimesByUserIds(any())).thenAnswer(call -> {
            List<RoleRowTime> found = new ArrayList<>();
            idsAsked(call).forEach(id -> rowsOf(id).stream().filter(row -> row.instituteId != null).forEach(found::add));
            return found;
        });
        when(userRoles.findFirstByUserIdAndInstituteIdAndRoleNamesAndStatuses(any(), any(), anyList(), anyList()))
                .thenAnswer(call -> {
                    List<String> names = call.getArgument(2);
                    List<String> statuses = call.getArgument(3);
                    return rowsOf(call.getArgument(0, String.class)).stream()
                            .filter(row -> Objects.equals(row.instituteId, call.getArgument(1, String.class))
                                    && names.contains(row.roleName)
                                    && row.status != null && statuses.contains(row.status))
                            .findFirst().map(Row::entity);
                });
        when(userRoles.findUserRolesByUserIdAndStatusesAndRoleNames(any(), anyList(), anyList()))
                .thenAnswer(call -> {
                    List<String> statuses = call.getArgument(1);
                    List<String> names = call.getArgument(2);
                    return rowsOf(call.getArgument(0, String.class)).stream()
                            .filter(row -> names.contains(row.roleName)
                                    && row.status != null && statuses.contains(row.status))
                            .map(Row::entity).toList();
                });
        when(roleCatalogue.findByNameIn(anyList())).thenAnswer(call -> {
            List<String> names = call.getArgument(0);
            return roles.stream().filter(role -> names.contains(role.getName())).toList();
        });
        builtInRoles("ADMIN", "TEACHER", "STUDENT", "PARENT", "GUARDIAN", "EVALUATOR", "CONTENT CREATOR",
                "ASSESSMENT CREATOR", "MENTOR", "COUNSELLOR", "HR_ADMIN", "HR_MANAGER", "DEMO_READ_ONLY",
                "COMMERCE_STORE_MANAGER", "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_POS_CASHIER", "COMMERCE_ACCOUNTANT");
        written.start();
        modesLog.addAppender(written);
    }

    @Override
    public void close() {
        modesLog.detachAppender(written);
    }

    private List<Row> rowsOf(String userId) {
        return rowsByUser.getOrDefault(userId, List.of());
    }

    /** The ids a query was called with; none while a test is stubbing the call again. */
    private static Collection<String> idsAsked(InvocationOnMock call) {
        Collection<String> ids = call.getArgument(0);
        return ids == null ? List.of() : ids;
    }

    /** An ACTIVE role row, created a day after the row added before it. Returns the row's id. */
    public String role(String userId, String instituteId, String roleName) {
        return role(userId, instituteId, roleName, "ACTIVE");
    }

    /** A role row of this status, created a day after the row added before it. Returns the row's id. */
    public String role(String userId, String instituteId, String roleName, String status) {
        nextRowTime = nextRowTime.plusDays(1);
        return roleAt(userId, instituteId, roleName, status, nextRowTime);
    }

    /** A role row with a given creation time (null: none). Returns the row's id. */
    public String roleAt(String userId, String instituteId, String roleName, String status, LocalDateTime createdAt) {
        String id = "row-" + (rowsById.size() + 1);
        Row row = new Row(id, userId, instituteId, roleName, status, createdAt);
        rowsByUser.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
        rowsById.put(id, row);
        return id;
    }

    /** Takes every role row of this person away again. */
    public void forget(String userId) {
        List<Row> gone = rowsByUser.remove(userId);
        if (gone != null) {
            gone.forEach(row -> rowsById.remove(row.id));
        }
    }

    /** Roles every institute may use. */
    public void builtInRoles(String... names) {
        for (String name : names) {
            customRole(null, name);
        }
    }

    /** A role one institute made for itself. */
    public void customRole(String instituteId, String name) {
        Role role = new Role();
        role.setId("role-" + (roles.size() + 1));
        role.setName(name);
        role.setInstituteId(instituteId);
        roles.add(role);
    }

    public UserAccountAccessGuard accessGuard(Mode roleGrants, Mode liveRows, Mode sharedAccounts) {
        return accessGuard(MembershipRuleModes.of(roleGrants, liveRows, sharedAccounts));
    }

    public UserAccountAccessGuard accessGuard(MembershipRuleModes modes) {
        return new UserAccountAccessGuard(roleRows, mock(UserInstituteLinkClient.class),
                mock(InstitutePolicyService.class), modes);
    }

    public AdminRoleGrantGuard grantGuard(Mode roleGrants) {
        return new AdminRoleGrantGuard(userRoles, roleCatalogue, MembershipRuleModes.of(roleGrants, Mode.LOG, Mode.LOG));
    }

    public static CustomUserDetails caller(String userId) {
        User user = new User();
        user.setId(userId);
        user.setUsername(userId);
        user.setRootUser(false);
        return new CustomUserDetails(user, A, List.of());
    }

    /**
     * The lines of the role-grants and login-membership rules written since the last
     * {@link #forgetLines()}, in order.
     */
    public List<String> lines() {
        return linesOf("ROLE_GRANT_", "LOGIN_MEMBERSHIP_");
    }

    /** The same for the team-writes and account-edit rules. */
    public List<String> writeLines() {
        return linesOf("TEAM_WRITE_", "ACCOUNT_EDIT_");
    }

    private List<String> linesOf(String... prefixes) {
        return written.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> Arrays.stream(prefixes).anyMatch(line::startsWith)).toList();
    }

    public void forgetLines() {
        written.list.clear();
    }

    /** Runs {@code test} with these user ids on the platform super-admin list. */
    public static void withPlatformAccounts(Set<String> userIds, Runnable test) {
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(argThat(id -> id != null && userIds.contains(id))))
                    .thenReturn(true);
            list.when(() -> SuperAdminAuthUtil.requireSuperAdmin(
                    argThat(caller -> caller != null && userIds.contains(caller.getUserId()))))
                    .thenAnswer(call -> null);
            test.run();
        }
    }
}
