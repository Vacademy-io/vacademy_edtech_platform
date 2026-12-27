package vacademy.io.auth_service.feature.user.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.mockito.MockedStatic;
import org.mockito.invocation.InvocationOnMock;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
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
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * The people of a few institutes for the tests of the staged membership rules: their role rows
 * (institute, role, status, when created), the role catalogue, the two guards built over them in
 * a chosen mode, and the lines {@link MembershipRuleModes} writes. Rows the services save, change or
 * delete through {@link #userRoles} are what the next read gives.
 */
public final class InstitutePeople implements AutoCloseable {

    public static final String A = "inst-a";
    public static final String B = "inst-b";
    public static final String C = "inst-c";

    public final UserInstituteRoleRepository roleRows = mock(UserInstituteRoleRepository.class);
    public final UserRoleRepository userRoles = mock(UserRoleRepository.class);
    public final RoleRepository roleCatalogue = mock(RoleRepository.class);

    private final List<UserRole> stored = new ArrayList<>();
    private int rowsAdded;
    private final List<Role> roles = new ArrayList<>();
    private final Logger modesLog = (Logger) LoggerFactory.getLogger(MembershipRuleModes.class);
    private final ListAppender<ILoggingEvent> written = new ListAppender<>();
    private LocalDateTime nextRowTime = LocalDateTime.of(2024, 1, 1, 9, 0);
    /** The time of the save that is running, see {@link #inOneSave}; null outside of one. */
    private LocalDateTime saveTime;

    /** A stored row as the two projections of {@link UserInstituteRoleRepository} read it. */
    private record Row(UserRole row) implements UserRoleRow, RoleRowTime {
        public String getId() { return row.getId(); }
        public String getUserId() { return row.getUser().getId(); }
        public String getInstituteId() { return row.getInstituteId(); }
        public String getRoleName() { return row.getRole().getName(); }
        public String getStatus() { return row.getStatus(); }
        public LocalDateTime getCreatedAt() { return row.getCreatedAt(); }
        public LocalDateTime getUpdatedAt() { return row.getUpdatedAt(); }
    }

    public InstitutePeople() {
        when(roleRows.findInstituteRolesByUserId(anyString()))
                .thenAnswer(call -> new ArrayList<>(rowsOf(call.getArgument(0, String.class))));
        when(roleRows.findInstituteRolesByUserIds(any())).thenAnswer(call -> {
            List<UserRoleRow> found = new ArrayList<>();
            idsAsked(call).forEach(id -> found.addAll(rowsOf(id)));
            return found;
        });
        when(roleRows.findRowsByIds(any())).thenAnswer(call -> stored.stream()
                .filter(row -> idsAsked(call).contains(row.getId())).map(row -> (UserRoleRow) new Row(row)).toList());
        // As the query does: every row of these people that names an institute, whatever its status.
        when(roleRows.findRoleRowTimesByUserIds(any())).thenAnswer(call -> {
            List<RoleRowTime> found = new ArrayList<>();
            idsAsked(call).forEach(id -> rowsOf(id).stream().filter(row -> row.getInstituteId() != null).forEach(found::add));
            return found;
        });
        when(userRoles.findFirstByUserIdAndInstituteIdAndRoleNamesAndStatuses(any(), any(), anyList(), anyList()))
                .thenAnswer(call -> {
                    List<String> names = call.getArgument(2);
                    List<String> statuses = call.getArgument(3);
                    return rowsOf(call.getArgument(0, String.class)).stream()
                            .filter(row -> Objects.equals(row.getInstituteId(), call.getArgument(1, String.class))
                                    && names.contains(row.getRoleName())
                                    && row.getStatus() != null && statuses.contains(row.getStatus()))
                            .findFirst().map(Row::row);
                });
        when(userRoles.findUserRolesByUserIdAndStatusesAndRoleNames(any(), anyList(), anyList()))
                .thenAnswer(call -> {
                    List<String> statuses = call.getArgument(1);
                    List<String> names = call.getArgument(2);
                    return rowsOf(call.getArgument(0, String.class)).stream()
                            .filter(row -> names.contains(row.getRoleName())
                                    && row.getStatus() != null && statuses.contains(row.getStatus()))
                            .map(Row::row).toList();
                });
        when(userRoles.findByUser(any())).thenAnswer(call -> call.getArgument(0) == null ? List.of()
                : rowsOf(call.getArgument(0, User.class).getId()).stream().map(Row::row).toList());
        when(userRoles.saveAll(any())).thenAnswer(call -> {
            Iterable<UserRole> saved = call.getArgument(0);
            if (saved != null) {
                saved.forEach(row -> {
                    LocalDateTime now = saveTime != null ? saveTime : nextTime();
                    if (row.getId() == null) {
                        store(row, now);
                    } else {
                        row.setUpdatedAt(now);
                    }
                });
            }
            return saved;
        });
        when(userRoles.findAllById(any())).thenAnswer(call -> {
            Iterable<String> ids = call.getArgument(0);
            List<UserRole> found = new ArrayList<>();
            if (ids != null) {
                ids.forEach(id -> stored.stream().filter(row -> row.getId().equals(id)).forEach(found::add));
            }
            return found;
        });
        doAnswer(call -> {
            Iterable<UserRole> deleted = call.getArgument(0);
            deleted.forEach(stored::remove);
            return null;
        }).when(userRoles).deleteAll(any());
        when(roleCatalogue.findByNameIn(anyList())).thenAnswer(call -> {
            List<String> names = call.getArgument(0);
            return roles.stream().filter(role -> names.contains(role.getName())).toList();
        });
        when(roleCatalogue.findByName(any())).thenAnswer(call ->
                roles.stream().filter(role -> role.getName().equals(call.getArgument(0))).findFirst());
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
        return stored.stream().filter(row -> row.getUser().getId().equals(userId)).map(Row::new).toList();
    }

    private LocalDateTime nextTime() {
        nextRowTime = nextRowTime.plusDays(1);
        return nextRowTime;
    }

    /** As the database does: both times are the time of the insert, and a later change moves the second. */
    private String store(UserRole row, LocalDateTime createdAt) {
        row.setId("row-" + ++rowsAdded);
        row.setCreatedAt(createdAt);
        row.setUpdatedAt(createdAt);
        stored.add(row);
        return row.getId();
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
        return roleAt(userId, instituteId, roleName, status, nextTime());
    }

    /**
     * Runs a save that is one transaction: the rows it adds, and the rows it changes, all carry its
     * time, which is a day after the row added before it.
     */
    public void inOneSave(Runnable save) {
        saveTime = nextTime();
        try {
            save.run();
        } finally {
            saveTime = null;
        }
    }

    /** The service behind user-details/update, over these people's role rows. */
    public UserService userService() {
        UserRepository accounts = mock(UserRepository.class);
        when(accounts.findById(anyString())).thenAnswer(call -> {
            User account = new User();
            account.setId(call.getArgument(0));
            return Optional.of(account);
        });
        when(accounts.save(any())).thenAnswer(call -> call.getArgument(0));
        UserService service = new UserService();
        ReflectionTestUtils.setField(service, "userRepository", accounts);
        ReflectionTestUtils.setField(service, "roleRepository", roleCatalogue);
        ReflectionTestUtils.setField(service, "userRoleRepository", userRoles);
        return service;
    }

    /** A role row with a given creation time that was last changed (here: removed) at another. Returns its id. */
    public String roleAt(String userId, String instituteId, String roleName, String status, LocalDateTime createdAt,
                         LocalDateTime updatedAt) {
        String id = roleAt(userId, instituteId, roleName, status, createdAt);
        stored.get(stored.size() - 1).setUpdatedAt(updatedAt);
        return id;
    }

    /** A role row with a given creation time (null: none). Returns the row's id. */
    public String roleAt(String userId, String instituteId, String roleName, String status, LocalDateTime createdAt) {
        User user = new User();
        user.setId(userId);
        UserRole row = new UserRole();
        row.setUser(user);
        row.setRole(roles.stream().filter(role -> role.getName().equals(roleName)).findFirst().orElseGet(() -> {
            Role unlisted = new Role();
            unlisted.setName(roleName);
            return unlisted;
        }));
        row.setInstituteId(instituteId);
        row.setStatus(status);
        return store(row, createdAt);
    }

    /** Takes every role row of this person away again. */
    public void forget(String userId) {
        stored.removeIf(row -> row.getUser().getId().equals(userId));
    }

    /** What is stored of this person, oldest first, one {@code id institute role status} for each row. */
    public List<String> rowsHeldBy(String userId) {
        return rowsOf(userId).stream()
                .sorted(Comparator.comparing(Row::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .map(row -> row.getId() + " " + row.getInstituteId() + " " + row.getRoleName() + " " + row.getStatus())
                .toList();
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

    /** For tests of something else: nobody's login is kept back, and no line is written. */
    public static UserAccountAccessGuard accessGuardOff() {
        return new UserAccountAccessGuard(mock(UserInstituteRoleRepository.class), mock(UserInstituteLinkClient.class),
                mock(InstitutePolicyService.class), MembershipRuleModes.of(Mode.OFF, Mode.OFF, Mode.OFF));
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
