package vacademy.io.auth_service.feature.user.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Five staged rules about the people of an institute. Each is {@code off}, {@code log} or
 * {@code enforce}, read once at start-up; any other value reads as {@code log}.
 * <ul>
 *   <li>{@code security.role-grants.mode} (env SECURITY_ROLE_GRANTS_MODE): who may be given a role,
 *       and which, through the role, invitation and user-details routes
 *       ({@link AdminRoleGrantGuard}, {@link UserAccountAccessGuard}). Line
 *       {@code ROLE_GRANT_WOULD_REFUSE};</li>
 *   <li>{@code security.login-membership.live-rows.mode} (env
 *       SECURITY_LOGIN_MEMBERSHIP_LIVE_ROWS_MODE): for managing a person's login, a person with
 *       live role rows belongs only to the institutes those are in. Someone without any is managed
 *       as without this rule. Line {@code LOGIN_MEMBERSHIP_WOULD_REFUSE reason=row_not_live};</li>
 *   <li>{@code security.login-membership.shared-accounts.mode} (env
 *       SECURITY_LOGIN_MEMBERSHIP_SHARED_ACCOUNTS_MODE): the login of a person who belongs to
 *       more than one institute, on the login screens and wherever one of our services works with a
 *       login for an institute ({@link LoginUse}). Line
 *       {@code LOGIN_MEMBERSHIP_WOULD_REFUSE reason=later_institute}, for a {@link LoginUse} also
 *       {@code reason=staff_elsewhere};</li>
 *   <li>{@code security.team-writes.mode} (env SECURITY_TEAM_WRITES_MODE): who may change an
 *       institute's teams and its device limit and take roles away with remove-user-roles, and who
 *       may be put in a team. Line {@code TEAM_WRITE_WOULD_REFUSE};</li>
 *   <li>{@code security.account-edit.mode} (env SECURITY_ACCOUNT_EDIT_MODE): the username, email and
 *       mobile number of another person through update-user. Line
 *       {@code ACCOUNT_EDIT_WOULD_REFUSE}.</li>
 * </ul>
 * {@code off}: the rule is not looked at and nothing is written. {@code log}: every request is
 * answered as it is without the rule, and the line is written where the rule would have refused.
 * {@code enforce}: the rule refuses with HTTP 403 and writes the same line. A few reasons of
 * {@code ROLE_GRANT_WOULD_REFUSE} never refuse in any mode; the guards name them.
 *
 * <p>The lines carry user and institute ids, counts, role names, the name of the service that calls a
 * signed route, and fixed words.
 */
@Component
public class MembershipRuleModes {

    public static final String ROLE_GRANTS_PROPERTY = "security.role-grants.mode";
    public static final String LIVE_ROWS_PROPERTY = "security.login-membership.live-rows.mode";
    public static final String SHARED_ACCOUNTS_PROPERTY = "security.login-membership.shared-accounts.mode";
    public static final String TEAM_WRITES_PROPERTY = "security.team-writes.mode";
    public static final String ACCOUNT_EDIT_PROPERTY = "security.account-edit.mode";

    static final String ROLE_GRANT_MARKER = "ROLE_GRANT_WOULD_REFUSE";
    static final String LOGIN_MARKER = "LOGIN_MEMBERSHIP_WOULD_REFUSE";
    static final String TEAM_WRITE_MARKER = "TEAM_WRITE_WOULD_REFUSE";
    static final String ACCOUNT_EDIT_MARKER = "ACCOUNT_EDIT_WOULD_REFUSE";

    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_ROLE_NAMES = 5;
    private static final int MAX_ROLE_NAME_LENGTH = 40;

    private static final Logger log = LoggerFactory.getLogger(MembershipRuleModes.class);

    public enum Mode {
        OFF, LOG, ENFORCE;

        /** {@code off} and {@code enforce} in any case, with or without padding; everything else is {@code log}. */
        public static Mode parse(String value) {
            if (value == null) {
                return LOG;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "off" -> OFF;
                case "enforce" -> ENFORCE;
                default -> LOG;
            };
        }

        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The routes {@code ROLE_GRANT_WOULD_REFUSE} names. */
    public enum GrantRoute {
        ADD_USER_ROLES("addUserRoles"),
        REMOVE_USER_ROLES("removeUserRoles"),
        UPDATE_ROLE_STATUS("updateRoleStatus"),
        INVITE("invite"),
        INVITATION_UPDATE("invitationUpdate"),
        USER_DETAILS_UPDATE("userDetailsUpdate"),
        /** The two routes one of our services calls, with no signed-in person behind the request. */
        SIGNED_INVITE("signedInvite"),
        SIGNED_ADD_USER_ROLES("signedAddUserRoles");

        private final String word;

        GrantRoute(String word) {
            this.word = word;
        }

        public String word() {
            return word;
        }

        boolean signed() {
            return this == SIGNED_INVITE || this == SIGNED_ADD_USER_ROLES;
        }
    }

    /**
     * The routes {@code TEAM_WRITE_WOULD_REFUSE} names, by the constant in lower case.
     * ADD_MEMBER_INTERNAL and SYNC_MAX_SESSIONS are the signed ones.
     */
    public enum TeamRoute {
        CREATE_TEAM, UPDATE_TEAM, DELETE_TEAM, ADD_MEMBER, UPDATE_MEMBER, REMOVE_MEMBER, ADD_MEMBER_INTERNAL,
        UPDATE_MAX_SESSIONS, SYNC_MAX_SESSIONS, REMOVE_USER_ROLES;

        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * What one of our services works with a person's login for, in the name of an institute
     * ({@link UserAccountAccessGuard#loginsKeptFrom}): the route word of the line it writes.
     */
    public enum LoginUse {
        /** The learner portal, opened for a learner by staff or by a guardian. */
        LEARNER_SESSION("learnerSession"),
        /** A personal sign-in link, when it is made. */
        LOGIN_CODE("loginCode"),
        /** The same link, when it is opened. */
        LOGIN_CODE_REDEEM("loginCodeRedeem"),
        /** The stored username and password, for an enrolment, an admission or an automation. */
        STORED_LOGIN("storedLogin"),
        /** The password shown in a mail about an enrolment. */
        ENROLMENT_MAIL("enrolmentMail"),
        /** A guardian account that is made for a learner. */
        GUARDIAN_ACCOUNT("guardianAccount");

        private final String word;

        LoginUse(String word) {
            this.word = word;
        }

        public String word() {
            return word;
        }
    }

    private final Mode roleGrants;
    private final Mode liveRows;
    private final Mode sharedAccounts;
    private final Mode teamWrites;
    private final Mode accountEdit;

    @Autowired
    public MembershipRuleModes(@Value("${" + ROLE_GRANTS_PROPERTY + ":log}") String roleGrants,
                               @Value("${" + LIVE_ROWS_PROPERTY + ":log}") String liveRows,
                               @Value("${" + SHARED_ACCOUNTS_PROPERTY + ":log}") String sharedAccounts,
                               @Value("${" + TEAM_WRITES_PROPERTY + ":log}") String teamWrites,
                               @Value("${" + ACCOUNT_EDIT_PROPERTY + ":log}") String accountEdit) {
        this(Mode.parse(roleGrants), Mode.parse(liveRows), Mode.parse(sharedAccounts), Mode.parse(teamWrites),
                Mode.parse(accountEdit));
        log.info("{}={}", ROLE_GRANTS_PROPERTY, this.roleGrants.word());
        log.info("{}={}", LIVE_ROWS_PROPERTY, this.liveRows.word());
        log.info("{}={}", SHARED_ACCOUNTS_PROPERTY, this.sharedAccounts.word());
        log.info("{}={}", TEAM_WRITES_PROPERTY, this.teamWrites.word());
        log.info("{}={}", ACCOUNT_EDIT_PROPERTY, this.accountEdit.word());
    }

    private MembershipRuleModes(Mode roleGrants, Mode liveRows, Mode sharedAccounts, Mode teamWrites,
                                Mode accountEdit) {
        this.roleGrants = roleGrants == null ? Mode.LOG : roleGrants;
        this.liveRows = liveRows == null ? Mode.LOG : liveRows;
        this.sharedAccounts = sharedAccounts == null ? Mode.LOG : sharedAccounts;
        this.teamWrites = teamWrites == null ? Mode.LOG : teamWrites;
        this.accountEdit = accountEdit == null ? Mode.LOG : accountEdit;
    }

    /** The given modes, for a guard built by hand. Nothing is written at construction. */
    public static MembershipRuleModes of(Mode roleGrants, Mode liveRows, Mode sharedAccounts) {
        return of(roleGrants, liveRows, sharedAccounts, Mode.LOG, Mode.LOG);
    }

    public static MembershipRuleModes of(Mode roleGrants, Mode liveRows, Mode sharedAccounts, Mode teamWrites,
                                         Mode accountEdit) {
        return new MembershipRuleModes(roleGrants, liveRows, sharedAccounts, teamWrites, accountEdit);
    }

    /** Every rule in {@code log}, as when no property is set. */
    public static MembershipRuleModes allLog() {
        return of(Mode.LOG, Mode.LOG, Mode.LOG);
    }

    public Mode roleGrants() {
        return roleGrants;
    }

    public Mode liveRows() {
        return liveRows;
    }

    public Mode sharedAccounts() {
        return sharedAccounts;
    }

    public Mode teamWrites() {
        return teamWrites;
    }

    public Mode accountEdit() {
        return accountEdit;
    }

    /**
     * {@code ROLE_GRANT_WOULD_REFUSE}: one request the role-grants rule refuses, would refuse, or
     * only notes. {@code targetUserId} and {@code roleNames} may be null.
     *
     * @param callerId the signed-in person; on a signed route the client name of the calling service,
     *                 which is written behind the route word ({@code signedInvite.<client>})
     */
    void roleGrant(GrantRoute route, String callerId, String instituteId, String targetUserId,
                   Collection<String> roleNames, String reason) {
        String caller = plainId(callerId);
        log.warn("{} route={} user={} institute={} target={} roles={} reason={} mode={}", ROLE_GRANT_MARKER,
                route.signed() ? route.word() + "." + caller : route.word(), route.signed() ? "-" : caller,
                plainId(instituteId), plainId(targetUserId), plainRoleNames(roleNames), reason, roleGrants.word());
    }

    /** The same for a request that names many people, of whom {@code people} are what it is about. */
    void roleGrantOfMany(GrantRoute route, String callerUserId, String instituteId, int people, int of, String reason) {
        log.warn("{} route={} user={} institute={} target=- people={} of={} roles=- reason={} mode={}",
                ROLE_GRANT_MARKER, route.word(), plainId(callerUserId), plainId(instituteId), people, of, reason,
                roleGrants.word());
    }

    /** {@code LOGIN_MEMBERSHIP_WOULD_REFUSE} for one person whose only rows with the viewer are not live. */
    void rowNotLive(String route, String viewerUserId, String targetUserId) {
        log.warn("{} route={} viewer={} target={} reason=row_not_live mode={}", LOGIN_MARKER, route,
                plainId(viewerUserId), plainId(targetUserId), liveRows.word());
    }

    /** {@code LOGIN_MEMBERSHIP_WOULD_REFUSE} for one person who belongs to {@code institutes} institutes. */
    void laterInstitute(String route, String viewerUserId, String targetUserId, int institutes) {
        log.warn("{} route={} viewer={} target={} reason=later_institute institutes={} mode={}", LOGIN_MARKER,
                route, plainId(viewerUserId), plainId(targetUserId), institutes, sharedAccounts.word());
    }

    /**
     * {@code LOGIN_MEMBERSHIP_WOULD_REFUSE reason=row_not_live} for a request that names many people:
     * the rule keeps back {@code withheld} of the {@code of} logins the other rules give the viewer.
     */
    void rowsNotLive(String route, String viewerUserId, int withheld, int of) {
        withheld(route, viewerUserId, withheld, of, "row_not_live", liveRows);
    }

    /** {@code LOGIN_MEMBERSHIP_WOULD_REFUSE reason=later_institute} for a request that names many people. */
    void laterInstitutes(String route, String viewerUserId, int withheld, int of) {
        withheld(route, viewerUserId, withheld, of, "later_institute", sharedAccounts);
    }

    /**
     * {@code LOGIN_MEMBERSHIP_WOULD_REFUSE} for one person whose login an institute does not get.
     * {@code viewerUserId} is null when no signed-in person asks.
     *
     * @param reason {@code later_institute}, or {@code staff_elsewhere} for someone who joined the
     *               institute first and works in another
     */
    void loginKept(LoginUse use, String instituteId, String viewerUserId, String targetUserId, String reason,
                   int institutes) {
        log.warn("{} route={} institute={} viewer={} target={} reason={} institutes={} mode={}",
                LOGIN_MARKER, use.word(), plainId(instituteId), plainId(viewerUserId), plainId(targetUserId),
                reason, institutes, sharedAccounts.word());
    }

    /** The same for a request that names many people: {@code withheld} of the {@code of} asked for. */
    void loginsKept(LoginUse use, String instituteId, String viewerUserId, int withheld, int of, String reasons) {
        log.warn("{} route={} institute={} viewer={} target=- withheld={} of={} reason={} mode={}",
                LOGIN_MARKER, use.word(), plainId(instituteId), plainId(viewerUserId), withheld, of, reasons,
                sharedAccounts.word());
    }

    private static void withheld(String route, String viewerUserId, int withheld, int of, String reason, Mode mode) {
        log.warn("{} route={} viewer={} target=- withheld={} of={} reason={} mode={}", LOGIN_MARKER, route,
                plainId(viewerUserId), withheld, of, reason, mode.word());
    }

    /**
     * A role-grants rule that could not be worked out. In {@code log} the request is then answered
     * as without the rule; in {@code enforce} the failure is the answer.
     */
    void roleGrantCheckFailed(GrantRoute route, String callerUserId, RuntimeException error) {
        log.warn("ROLE_GRANT_CHECK_FAILED route={} user={} error={} mode={}", route.word(), plainId(callerUserId),
                error.getClass().getSimpleName(), roleGrants.word());
    }

    /** The same for the shared-accounts rule, the only login rule that reads more than the rows already loaded. */
    void sharedAccountsCheckFailed(String route, String viewerUserId, RuntimeException error) {
        log.warn("LOGIN_MEMBERSHIP_CHECK_FAILED route={} viewer={} error={} mode={}", route, plainId(viewerUserId),
                error.getClass().getSimpleName(), sharedAccounts.word());
    }

    /**
     * {@code TEAM_WRITE_WOULD_REFUSE}: one request the team-writes rule refuses or would refuse.
     * {@code callerUserId} is null on a signed route, which has no signed-in person.
     */
    void teamWrite(TeamRoute route, String callerUserId, String instituteId, String reason) {
        log.warn("{} route={} user={} institute={} reason={} mode={}", TEAM_WRITE_MARKER, route.word(),
                plainId(callerUserId), plainId(instituteId), reason, teamWrites.word());
    }

    /** {@code ACCOUNT_EDIT_WOULD_REFUSE} for one update-user request that changes how another person logs in. */
    void loginIdentity(String callerUserId, String targetUserId) {
        log.warn("{} route=update_user user={} target={} reason=login_identity mode={}", ACCOUNT_EDIT_MARKER,
                plainId(callerUserId), plainId(targetUserId), accountEdit.word());
    }

    /** A team-writes rule that could not be worked out, answered as {@link #roleGrantCheckFailed} says. */
    void teamWriteCheckFailed(TeamRoute route, String callerUserId, RuntimeException error) {
        log.warn("TEAM_WRITE_CHECK_FAILED route={} user={} error={} mode={}", route.word(), plainId(callerUserId),
                error.getClass().getSimpleName(), teamWrites.word());
    }

    /** The same for the account-edit rule. */
    void accountEditCheckFailed(String callerUserId, RuntimeException error) {
        log.warn("ACCOUNT_EDIT_CHECK_FAILED route=update_user user={} error={} mode={}", plainId(callerUserId),
                error.getClass().getSimpleName(), accountEdit.word());
    }

    /** An id as it goes into a line: letters, digits, dot, underscore and hyphen, at most 64; {@code -} for none. */
    static String plainId(String id) {
        if (id == null) {
            return "-";
        }
        String kept = id.replaceAll("[^A-Za-z0-9._-]", "");
        if (kept.isEmpty()) {
            return "-";
        }
        return kept.length() > MAX_ID_LENGTH ? kept.substring(0, MAX_ID_LENGTH) : kept;
    }

    /** At most five role names, each letters, digits, underscore, space and hyphen only; {@code -} for none. */
    static String plainRoleNames(Collection<String> roleNames) {
        if (roleNames == null) {
            return "-";
        }
        Set<String> names = new LinkedHashSet<>();
        for (String name : roleNames) {
            if (name == null) {
                continue;
            }
            String kept = name.replaceAll("[^A-Za-z0-9_ -]", "").trim();
            if (kept.length() > MAX_ROLE_NAME_LENGTH) {
                kept = kept.substring(0, MAX_ROLE_NAME_LENGTH).trim();
            }
            if (!kept.isEmpty()) {
                names.add(kept);
            }
            if (names.size() == MAX_ROLE_NAMES) {
                break;
            }
        }
        return names.isEmpty() ? "-" : String.join(",", names);
    }
}
