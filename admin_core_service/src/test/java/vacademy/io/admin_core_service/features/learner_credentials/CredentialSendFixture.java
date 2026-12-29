package vacademy.io.admin_core_service.features.learner_credentials;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.learner.service.LearnerProfileEditGuard;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Predicate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * What the tests of the credential routes share: one institute with its people, the real
 * {@link InstituteAccessValidator} and {@link LearnerProfileEditGuard} over a mocked auth-service
 * and a mocked record lookup, and the lines {@link CredentialSendGuard} writes.
 *
 * <p>The mocked auth-service holds role rows and logins. Asked in a viewer's name it gives the
 * logins that person may see by its own rule ({@link #maySeeLogin}), so what a test expects
 * follows from the roles it hands out.
 */
public final class CredentialSendFixture implements AutoCloseable {

    public static final String INSTITUTE = "inst-1";
    public static final String OTHER_INSTITUTE = "inst-2";
    public static final String WOULD_REFUSE = "CREDENTIAL_SEND_WOULD_REFUSE";
    public static final String LOOKUP_FAILED = "CREDENTIAL_SEND_LOOKUP_FAILED";

    /** The three values of security.credential-sends.mode. */
    public static final List<String> MODES = List.of("off", "log", "enforce");

    public final AuthService authService = mock(AuthService.class);
    public final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    public final Roles validator = new Roles();

    private static final Set<String> LEARNER_ROLES = Set.of("STUDENT", "PARENT", "GUARDIAN");

    private final Map<String, List<Map<String, String>>> roleRows = new HashMap<>();
    private final Map<String, UserCredentials> logins = new HashMap<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(CredentialSendGuard.class);
    private final Level levelBefore = logger.getLevel();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    public CredentialSendFixture() {
        when(authService.getRoleMembershipsStrict(anyString()))
                .thenAnswer(inv -> roleRows.getOrDefault(inv.<String>getArgument(0), List.of()));
        when(authService.getUsersCredentials(anyList()))
                .thenAnswer(inv -> loginsOf(inv.getArgument(0), owner -> true));
        when(authService.getUsersCredentialsForViewer(anyList(), anyString())).thenAnswer(inv -> {
            String viewer = inv.getArgument(1);
            return loginsOf(inv.getArgument(0), owner -> maySeeLogin(viewer, owner));
        });
        when(authService.getUsersCredentialsShownTo(anyList(), anyString())).thenAnswer(inv -> {
            String viewer = inv.getArgument(1);
            return loginsOf(inv.getArgument(0), owner -> maySeeLogin(viewer, owner));
        });
        when(records.ofPerson(anyString())).thenReturn(List.of());
        when(records.ofLearnerOrLead(anyString())).thenReturn(List.of());
        when(records.ofTemplate(anyString())).thenReturn(List.of());
        clientId(INSTITUTE);
        logger.setLevel(Level.INFO);
        appender.start();
        logger.addAppender(appender);
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
        RequestContextHolder.resetRequestAttributes();
    }

    /**
     * The guard as the service builds it, with the given value of the switch. What it looks up
     * beside the request is looked up on the calling thread here, so the lines are there when the
     * request is answered.
     */
    public CredentialSendGuard guard(String mode) {
        return guard(mode, records, authService);
    }

    /** {@link #guard(String)} over another record lookup or another auth-service client. */
    public CredentialSendGuard guard(String mode, RecordInstituteResolver records, AuthService authService) {
        CredentialSendGuard guard = new CredentialSendGuard(validator, records,
                new LearnerProfileEditGuard(authService), authService, mode);
        ReflectionTestUtils.setField(guard, "besideTheRequest", (Executor) Runnable::run);
        return guard;
    }

    /** The guard exactly as the service builds it. */
    public CredentialSendGuard guardWithItsOwnThreads(String mode) {
        return new CredentialSendGuard(validator, records, new LearnerProfileEditGuard(authService), authService, mode);
    }

    /**
     * The real validator. The roles auth-service reports for a caller who holds a learner role
     * next to other names are given here; without an entry they cannot be read.
     */
    public static final class Roles extends InstituteAccessValidator {
        private final Map<String, Set<String>> active = new HashMap<>();
        public boolean learnersCreateCourses = true;

        public void active(String instituteId, String userId, String... roles) {
            active.put(instituteId + "::" + userId, Set.of(roles));
        }

        @Override
        protected Optional<Set<String>> activeRoleNamesAt(String instituteId, String userId) {
            return Optional.ofNullable(active.get(instituteId + "::" + userId));
        }

        @Override
        protected boolean learnersMayCreateCourses(String instituteId) {
            return learnersCreateCourses;
        }
    }

    /** The clientId header of the request in progress; null sends none. */
    public static void clientId(String id) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (id != null) {
            request.addHeader("clientId", id);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** Root flag set on every principal: learners and staff alike carry it, and it decides nothing here. */
    public static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** Puts {@code userId} on the platform allowlist for the duration of the returned scope. */
    public static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class);
        util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(inv -> userId.equals(inv.getArgument(0)));
        util.when(() -> SuperAdminAuthUtil.requireSuperAdmin(any())).thenAnswer(inv -> {
            CustomUserDetails user = inv.getArgument(0);
            if (user == null || !userId.equals(user.getUserId())) {
                throw new VacademyException("Super admin access required");
            }
            return null;
        });
        return util;
    }

    /** A caller signed in to the institute with these roles, which auth-service holds for them. */
    public CustomUserDetails member(String userId, String... roles) {
        for (String role : roles) {
            role(userId, INSTITUTE, role);
        }
        return principal(userId, roles);
    }

    /** A role row auth-service holds for the person. */
    public void role(String userId, String instituteId, String role) {
        role(userId, instituteId, role, "ACTIVE");
    }

    public void role(String userId, String instituteId, String role, String status) {
        Map<String, String> row = new HashMap<>();
        row.put("institute_id", instituteId);
        row.put("role_name", role);
        row.put("status", status);
        roleRows.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
    }

    /**
     * auth-service's rule for seeing a login, over the role rows given here: the person's own; and
     * another person's for staff of an institute that person belongs to, who are ADMIN wherever
     * that person is staff. Staff hold ADMIN, or roles of which none is a learner role.
     */
    private boolean maySeeLogin(String viewer, String owner) {
        Map<String, Set<String>> held = rolesByInstitute(viewer, Set.of("ACTIVE", "INVITED")::contains);
        Map<String, Set<String>> ownersRoles = rolesByInstitute(owner, status -> !"DELETED".equals(status));
        return viewer.equals(owner) || (ownersRoles.keySet().stream()
                        .map(institute -> held.getOrDefault(institute, Set.of()))
                        .anyMatch(roles -> roles.contains("ADMIN")
                                || (!roles.isEmpty() && roles.stream().noneMatch(LEARNER_ROLES::contains)))
                && ownersRoles.entrySet().stream()
                        .filter(at -> !LEARNER_ROLES.containsAll(at.getValue()))
                        .allMatch(at -> held.getOrDefault(at.getKey(), Set.of()).contains("ADMIN")));
    }

    private Map<String, Set<String>> rolesByInstitute(String userId, Predicate<String> status) {
        Map<String, Set<String>> roles = new HashMap<>();
        for (Map<String, String> row : roleRows.getOrDefault(userId, List.of())) {
            if (status.test(row.get("status"))) {
                roles.computeIfAbsent(row.get("institute_id"), k -> new HashSet<>()).add(row.get("role_name"));
            }
        }
        return roles;
    }

    private List<UserCredentials> loginsOf(List<String> userIds, Predicate<String> given) {
        return userIds.stream().distinct().filter(logins::containsKey).filter(given).map(logins::get).toList();
    }

    /** The institutes the person has an enrolment row or a form response in. */
    public void onRecordIn(String userId, String... institutes) {
        when(records.ofLearnerOrLead(userId)).thenReturn(List.of(institutes));
        when(records.ofPerson(userId)).thenReturn(List.of(institutes));
    }

    /** The institutes the person has a lead profile in, and no enrolment row or form response. */
    public void onlyALeadProfileIn(String userId, String... institutes) {
        when(records.ofPerson(userId)).thenReturn(List.of(institutes));
    }

    public void templateOf(String templateId, String... owners) {
        when(records.ofTemplate(templateId)).thenReturn(List.of(owners));
    }

    /** The person's record at auth-service, with an e-mail address at example.com. */
    public UserDTO person(String userId) {
        UserDTO user = new UserDTO();
        user.setId(userId);
        user.setFullName("Person " + userId);
        user.setUsername("name-" + userId);
        user.setEmail(userId + "@example.com");
        when(authService.getUsersFromAuthServiceByUserIds(List.of(userId))).thenReturn(List.of(user));
        return user;
    }

    public static UserCredentials login(String userId, String password) {
        UserCredentials login = new UserCredentials();
        login.setUserId(userId);
        login.setUsername("name-" + userId);
        login.setPassword(password);
        return login;
    }

    /** The login auth-service holds for the person; a null password is one that is not stored. */
    public void storedLogin(String userId, String password) {
        logins.put(userId, login(userId, password));
    }

    /** The lines of the guard written so far, the start-up line left out. */
    public List<String> written() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("CREDENTIAL_SEND_")).toList();
    }

    /** Every message of the guard's logger, with its level. */
    public List<String> everyMessage() {
        return appender.list.stream().map(e -> e.getLevel() + " " + e.getFormattedMessage()).toList();
    }

    public void clearLines() {
        appender.list.clear();
    }

    /** The line of a route where the person named is also the login's owner. */
    public static String refusedLine(String route, String user, String target, String reason, String mode) {
        return refusedLine(route, user, target, target, reason, mode);
    }

    public static String refusedLine(String route, String user, String target, String owner, String reason,
                                     String mode) {
        return WOULD_REFUSE + " route=" + route + " user=" + user + " institute=" + INSTITUTE + " target=" + target
                + " owner=" + owner + " reason=" + reason + " mode=" + mode;
    }

    /** The line of a route where the person named is also the login's owner. */
    public static String failedLine(String route, String user, String target, String error, String mode) {
        return failedLine(route, user, target, target, error, mode);
    }

    public static String failedLine(String route, String user, String target, String owner, String error,
                                    String mode) {
        return LOOKUP_FAILED + " route=" + route + " user=" + user + " institute=" + INSTITUTE + " target=" + target
                + " owner=" + owner + " error=" + error + " mode=" + mode;
    }
}
