package vacademy.io.auth_service.feature.user.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.GrantRoute;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.TeamRoute;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The five switches of {@link MembershipRuleModes}: each is off, log or enforce, log unless the
 * deployment says otherwise, named once when the service starts, and its lines carry ids, counts,
 * role names, the name of a calling service and fixed words in a fixed alphabet.
 */
class MembershipRuleModesTest {

    private final Logger modesLog = (Logger) LoggerFactory.getLogger(MembershipRuleModes.class);
    private ListAppender<ILoggingEvent> written;

    @BeforeEach
    void listen() {
        written = new ListAppender<>();
        written.start();
        modesLog.addAppender(written);
    }

    @AfterEach
    void stopListening() {
        modesLog.detachAppender(written);
    }

    private List<String> lines(Level level) {
        return written.list.stream().filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void eachSwitchIsLogUnlessTheDeploymentSaysSo() throws Exception {
        Properties properties = new Properties();
        try (java.io.InputStream in = getClass().getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        assertEquals("${SECURITY_ROLE_GRANTS_MODE:log}", properties.getProperty("security.role-grants.mode"));
        assertEquals("${SECURITY_LOGIN_MEMBERSHIP_LIVE_ROWS_MODE:log}",
                properties.getProperty("security.login-membership.live-rows.mode"));
        assertEquals("${SECURITY_LOGIN_MEMBERSHIP_SHARED_ACCOUNTS_MODE:log}",
                properties.getProperty("security.login-membership.shared-accounts.mode"));
        assertEquals("${SECURITY_TEAM_WRITES_MODE:log}", properties.getProperty("security.team-writes.mode"));
        assertEquals("${SECURITY_ACCOUNT_EDIT_MODE:log}", properties.getProperty("security.account-edit.mode"));

        // Without the property at all the code falls back to log as well.
        Constructor<MembershipRuleModes> injected = MembershipRuleModes.class.getConstructor(String.class,
                String.class, String.class, String.class, String.class);
        List<String> placeholders = Arrays.stream(injected.getParameters())
                .map(parameter -> parameter.getAnnotation(Value.class).value()).toList();
        assertEquals(List.of("${security.role-grants.mode:log}", "${security.login-membership.live-rows.mode:log}",
                "${security.login-membership.shared-accounts.mode:log}", "${security.team-writes.mode:log}",
                "${security.account-edit.mode:log}"), placeholders);

        MembershipRuleModes untouched = MembershipRuleModes.allLog();
        assertEquals(Mode.LOG, untouched.roleGrants());
        assertEquals(Mode.LOG, untouched.liveRows());
        assertEquals(Mode.LOG, untouched.sharedAccounts());
        assertEquals(Mode.LOG, untouched.teamWrites());
        assertEquals(Mode.LOG, untouched.accountEdit());
    }

    @Test
    void aValueThatCannotBeReadIsLog() {
        for (String off : List.of("off", "OFF", " Off ")) {
            assertEquals(Mode.OFF, Mode.parse(off), off);
        }
        for (String enforce : List.of("enforce", "ENFORCE", "\tEnforce\n")) {
            assertEquals(Mode.ENFORCE, Mode.parse(enforce), enforce);
        }
        for (String log : Arrays.asList("log", "LOG", null, "", "  ", "true", "false", "on", "enforced", "0", "enforce,log",
                "${SECURITY_ROLE_GRANTS_MODE}")) {
            assertEquals(Mode.LOG, Mode.parse(log), String.valueOf(log));
        }
        assertEquals("off", Mode.OFF.word());
        assertEquals("log", Mode.LOG.word());
        assertEquals("enforce", Mode.ENFORCE.word());
    }

    @Test
    void eachSwitchIsNamedOnceWhenTheServiceStarts() {
        MembershipRuleModes modes = new MembershipRuleModes("enforce", " OFF ", "not-a-mode", "Off", " enforce");
        assertEquals(Mode.ENFORCE, modes.roleGrants());
        assertEquals(Mode.OFF, modes.liveRows());
        assertEquals(Mode.LOG, modes.sharedAccounts());
        assertEquals(Mode.OFF, modes.teamWrites());
        assertEquals(Mode.ENFORCE, modes.accountEdit());
        assertEquals(List.of("security.role-grants.mode=enforce", "security.login-membership.live-rows.mode=off",
                "security.login-membership.shared-accounts.mode=log", "security.team-writes.mode=off",
                "security.account-edit.mode=enforce"), lines(Level.INFO));
    }

    @Test
    void modesHandedToAGuardBuiltByHandAreNotAnnounced() {
        // The same listener hears the start-up lines in the test above.
        MembershipRuleModes modes = MembershipRuleModes.of(Mode.ENFORCE, Mode.OFF, null);
        assertEquals(Mode.ENFORCE, modes.roleGrants());
        assertEquals(Mode.OFF, modes.liveRows());
        assertEquals(Mode.LOG, modes.sharedAccounts());
        assertEquals(Mode.LOG, modes.teamWrites());
        assertEquals(Mode.LOG, modes.accountEdit());
        modes = MembershipRuleModes.of(null, null, null, Mode.ENFORCE, Mode.OFF);
        assertEquals(Mode.LOG, modes.roleGrants());
        assertEquals(Mode.ENFORCE, modes.teamWrites());
        assertEquals(Mode.OFF, modes.accountEdit());
        assertEquals(List.of(), lines(Level.INFO));
    }

    @Test
    void aRoleGrantLineNamesTheRouteThePeopleTheRolesTheReasonAndTheMode() {
        MembershipRuleModes.of(Mode.ENFORCE, Mode.LOG, Mode.LOG).roleGrant(GrantRoute.ADD_USER_ROLES, "caller-1",
                "inst-1", "target-1", List.of("TEACHER", "CONTENT CREATOR"), "target_not_member");
        MembershipRuleModes.allLog().roleGrant(GrantRoute.UPDATE_ROLE_STATUS, "caller-1", "inst-1", null, null,
                "status_not_allowed");
        assertEquals(List.of(
                "ROLE_GRANT_WOULD_REFUSE route=addUserRoles user=caller-1 institute=inst-1 target=target-1"
                        + " roles=TEACHER,CONTENT CREATOR reason=target_not_member mode=enforce",
                "ROLE_GRANT_WOULD_REFUSE route=updateRoleStatus user=caller-1 institute=inst-1 target=-"
                        + " roles=- reason=status_not_allowed mode=log"), lines(Level.WARN));
        assertEquals(List.of("addUserRoles", "removeUserRoles", "updateRoleStatus", "invite", "invitationUpdate",
                "userDetailsUpdate", "signedInvite", "signedAddUserRoles"),
                Arrays.stream(GrantRoute.values()).map(GrantRoute::word).toList());
    }

    @Test
    void aSignedRouteNamesTheCallingServiceBehindTheRouteAndNoUser() {
        MembershipRuleModes modes = MembershipRuleModes.allLog();
        modes.roleGrant(GrantRoute.SIGNED_INVITE, "admin_core_service", "inst-1", null, List.of("DEMO_READ_ONLY"),
                "platform_role");
        modes.roleGrant(GrantRoute.SIGNED_ADD_USER_ROLES, "a client\n=x", "inst-1", "target-1",
                List.of("DEMO_READ_ONLY"), "platform_role");
        modes.roleGrant(GrantRoute.SIGNED_INVITE, null, "inst-1", null, null, "platform_role");
        assertEquals(List.of(
                "ROLE_GRANT_WOULD_REFUSE route=signedInvite.admin_core_service user=- institute=inst-1 target=-"
                        + " roles=DEMO_READ_ONLY reason=platform_role mode=log",
                "ROLE_GRANT_WOULD_REFUSE route=signedAddUserRoles.aclientx user=- institute=inst-1 target=target-1"
                        + " roles=DEMO_READ_ONLY reason=platform_role mode=log",
                "ROLE_GRANT_WOULD_REFUSE route=signedInvite.- user=- institute=inst-1 target=-"
                        + " roles=- reason=platform_role mode=log"), lines(Level.WARN));
        lines(Level.WARN).forEach(line -> assertTrue(line.matches("[A-Za-z0-9_ =,.-]+"), line));
    }

    @Test
    void aRoleGrantLineForManyPeopleCountsThem() {
        MembershipRuleModes.of(Mode.ENFORCE, Mode.LOG, Mode.LOG).roleGrantOfMany(GrantRoute.UPDATE_ROLE_STATUS,
                "caller-1", "inst-1", 2, 5, "staff_changes_staff");
        assertEquals(List.of("ROLE_GRANT_WOULD_REFUSE route=updateRoleStatus user=caller-1 institute=inst-1 target=-"
                + " people=2 of=5 roles=- reason=staff_changes_staff mode=enforce"), lines(Level.WARN));
        assertTrue(lines(Level.WARN).get(0).matches("[A-Za-z0-9_ =,.-]+"));
    }

    @Test
    void aLoginMembershipLineNamesOnePersonOrCountsMany() {
        MembershipRuleModes modes = MembershipRuleModes.of(Mode.LOG, Mode.ENFORCE, Mode.LOG);
        modes.rowNotLive("credentialsView", "viewer-1", "target-1");
        modes.laterInstitute("updatePassword", "viewer-1", "target-1", 3);
        modes.rowsNotLive("credentialsList", "viewer-1", 2, 40);
        modes.laterInstitutes("credentialsList", "viewer-1", 5, 40);
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsView viewer=viewer-1 target=target-1"
                        + " reason=row_not_live mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=updatePassword viewer=viewer-1 target=target-1"
                        + " reason=later_institute institutes=3 mode=log",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=viewer-1 target=- withheld=2 of=40"
                        + " reason=row_not_live mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=viewer-1 target=- withheld=5 of=40"
                        + " reason=later_institute mode=log"), lines(Level.WARN));
    }

    @Test
    void aTeamWriteLineNamesTheRouteTheCallerTheInstituteTheReasonAndTheMode() {
        MembershipRuleModes modes = MembershipRuleModes.of(Mode.LOG, Mode.LOG, Mode.LOG, Mode.ENFORCE, Mode.LOG);
        modes.teamWrite(TeamRoute.ADD_MEMBER, "caller-1", "inst-1", "member_not_here");
        // A signed route has no signed-in person.
        modes.teamWrite(TeamRoute.SYNC_MAX_SESSIONS, null, "inst 1\n", "range");
        assertEquals(List.of(
                "TEAM_WRITE_WOULD_REFUSE route=add_member user=caller-1 institute=inst-1 reason=member_not_here"
                        + " mode=enforce",
                "TEAM_WRITE_WOULD_REFUSE route=sync_max_sessions user=- institute=inst1 reason=range mode=enforce"),
                lines(Level.WARN));
        assertEquals(List.of("create_team", "update_team", "delete_team", "add_member", "update_member",
                "remove_member", "add_member_internal", "update_max_sessions", "sync_max_sessions",
                "remove_user_roles"), Arrays.stream(TeamRoute.values()).map(TeamRoute::word).toList());
    }

    @Test
    void anAccountEditLineNamesTheTwoPeopleAndTheMode() {
        MembershipRuleModes.of(Mode.LOG, Mode.LOG, Mode.LOG, Mode.LOG, Mode.ENFORCE)
                .loginIdentity("caller-1", "someone@example.com");
        assertEquals(List.of("ACCOUNT_EDIT_WOULD_REFUSE route=update_user user=caller-1 target=someoneexample.com"
                + " reason=login_identity mode=enforce"), lines(Level.WARN));
    }

    @Test
    void aLineKeepsIdsAndRoleNamesToAFixedAlphabet() {
        assertEquals("-", MembershipRuleModes.plainId(null));
        assertEquals("-", MembershipRuleModes.plainId(" \n"));
        assertEquals("user-1reasonx", MembershipRuleModes.plainId("user-1 reason=x\n"));
        assertEquals("someoneexample.com", MembershipRuleModes.plainId("someone@example.com"));
        assertEquals(64, MembershipRuleModes.plainId("a".repeat(200)).length());

        assertEquals("-", MembershipRuleModes.plainRoleNames(null));
        assertEquals("-", MembershipRuleModes.plainRoleNames(Arrays.asList(null, " ", "\n=")));
        assertEquals("CONTENT CREATOR,HR_ADMIN,front-desk", MembershipRuleModes.plainRoleNames(
                List.of(" CONTENT CREATOR ", "HR_ADMIN", "front-desk", "HR_ADMIN")));
        assertEquals("TEACHER reasonnone modeoff", MembershipRuleModes.plainRoleNames(
                List.of("TEACHER reason=none mode=off\n")));
        assertEquals("someoneexamplecom", MembershipRuleModes.plainRoleNames(List.of("someone@example.com")));
        // At most five names, each at most forty characters.
        assertEquals("R1,R2,R3,R4,R5", MembershipRuleModes.plainRoleNames(
                List.of("R1", "R2", "R3", "R4", "R5", "R6", "R7")));
        assertEquals(40, MembershipRuleModes.plainRoleNames(List.of("N".repeat(90))).length());

        MembershipRuleModes.allLog().roleGrant(GrantRoute.INVITE, "caller\n1", "inst 1", "target=1",
                List.of("R1", "R2", "R3", "R4", "R5", "R6"), "role_outside_usual_set");
        List<String> lines = lines(Level.WARN);
        assertEquals(List.of("ROLE_GRANT_WOULD_REFUSE route=invite user=caller1 institute=inst1 target=target1"
                + " roles=R1,R2,R3,R4,R5 reason=role_outside_usual_set mode=log"), lines);
        assertTrue(lines.get(0).matches("[A-Za-z0-9_ =,.-]+"), lines.get(0));
    }

    @Test
    void aCheckThatCouldNotRunIsNamedWithoutItsMessage() {
        MembershipRuleModes modes = MembershipRuleModes.allLog();
        modes.roleGrantCheckFailed(GrantRoute.INVITE, "caller-1", new IllegalStateException("someone@example.com"));
        modes.sharedAccountsCheckFailed("credentialsList", "viewer-1", new IllegalStateException("secret"));
        modes.teamWriteCheckFailed(TeamRoute.ADD_MEMBER_INTERNAL, null, new IllegalStateException("secret"));
        modes.accountEditCheckFailed("caller-1", new IllegalStateException("someone@example.com"));
        assertEquals(List.of("ROLE_GRANT_CHECK_FAILED route=invite user=caller-1 error=IllegalStateException mode=log",
                "LOGIN_MEMBERSHIP_CHECK_FAILED route=credentialsList viewer=viewer-1 error=IllegalStateException"
                        + " mode=log",
                "TEAM_WRITE_CHECK_FAILED route=add_member_internal user=- error=IllegalStateException mode=log",
                "ACCOUNT_EDIT_CHECK_FAILED route=update_user user=caller-1 error=IllegalStateException mode=log"),
                lines(Level.WARN));
    }
}
