package vacademy.io.auth_service.feature.user.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.admin_core_service.service.LearnerLoginGrantClient;
import vacademy.io.auth_service.feature.admin_core_service.service.LearnerLoginGrantClient.Grants;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.HeldRole;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.auth.service.UserRoleService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Who, among an institute's staff, may see, set or use a learner's login: its admins, and the roles
 * they allowed it in Display Settings ({@link LearnerLoginGrantClient}). A guardian's login counts as
 * a learner's.
 *
 * <p>{@code security.learner-logins.mode} (env SECURITY_LEARNER_LOGINS_MODE): {@code log} (default)
 * answers every request as without the rule and writes {@code LEARNER_LOGIN_WOULD_REFUSE} where it
 * would have refused; {@code enforce} refuses and writes the same line; {@code off} does neither.
 * {@link UserAccountAccessGuard} asks it after its own rules, so this one only ever takes away.
 */
@Component
public class LearnerLoginRights {

    public static final String PROPERTY = "security.learner-logins.mode";

    private static final Logger log = LoggerFactory.getLogger(LearnerLoginRights.class);

    /** What is done with the login; the word is the one admin-core answers with. */
    public enum Right {
        VIEW("view", "Your role cannot see learners' login details"),
        EDIT("edit", "Your role cannot change learners' login details"),
        PORTAL("portal", "Your role cannot open a learner's portal");

        private final String word;
        private final String refusal;

        Right(String word, String refusal) {
            this.word = word;
            this.refusal = refusal + ". An admin can allow it in Settings, under Display Settings.";
        }

        public String word() {
            return word;
        }

        public String refusal() {
            return refusal;
        }
    }

    private final UserInstituteRoleRepository roleRows;
    private final LearnerLoginGrantClient grantClient;
    private final Mode mode;

    public LearnerLoginRights(UserInstituteRoleRepository roleRows, LearnerLoginGrantClient grantClient,
                              @Value("${" + PROPERTY + ":log}") String mode) {
        this.roleRows = roleRows;
        this.grantClient = grantClient;
        this.mode = Mode.parse(mode);
        log.info("{}={}", PROPERTY, this.mode.word());
    }

    public Mode mode() {
        return mode;
    }

    /**
     * Whether a role this person holds in an institute was allowed {@code right} there. For one
     * request: the person's roles are read once, on the first question. Being staff or an admin of
     * the institute is the caller's to check.
     */
    public Predicate<String> allowedTo(String userId, Right right) {
        Map<String, Boolean> answers = new HashMap<>();
        List<?>[] held = new List<?>[1];
        return institute -> institute != null && answers.computeIfAbsent(institute, i -> {
            if (held[0] == null) {
                List<HeldRole> rows = roleRows.findHeldRoles(userId, UserRoleService.ACCESS_GRANTING_STATUSES);
                held[0] = rows == null ? List.of() : rows;
            }
            List<HeldRole> here = held[0].stream().map(HeldRole.class::cast)
                    .filter(role -> i.equals(role.getInstituteId()))
                    .filter(role -> UserRoleService.isStaffRoleName(role.getRoleName())
                            && !AuthConstants.isCommerceRole(role.getRoleName()))
                    .toList();
            if (here.isEmpty()) {
                return false;
            }
            Grants grants = grantClient.of(i);
            return here.stream().anyMatch(role -> grants.allow(role.getRoleId(), right.word()));
        });
    }

    /** One line per request: how many of the people it names, and the one it names when that is one. */
    void refused(Right right, String route, String viewerUserId, String institute, String person, int refused,
                 int of) {
        log.warn("LEARNER_LOGIN_WOULD_REFUSE right={} route={} user={} institute={} person={} refused={} of={} mode={}",
                right.word(), route, MembershipRuleModes.plainId(viewerUserId), MembershipRuleModes.plainId(institute),
                MembershipRuleModes.plainId(person), refused, of, mode.word());
    }

    void checkFailed(Right right, String route, String viewerUserId, RuntimeException e) {
        log.warn("LEARNER_LOGIN_CHECK_FAILED right={} route={} user={} error={}", right.word(), route,
                MembershipRuleModes.plainId(viewerUserId), e.getClass().getSimpleName());
    }
}
