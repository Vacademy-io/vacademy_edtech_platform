package vacademy.io.auth_service.feature.user.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.auth.service.LoginCutoffService;
import vacademy.io.auth_service.feature.user.dto.CredentialShareResult;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.dto.UserTopLevelDto;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.A;
import static vacademy.io.auth_service.feature.user.service.InstitutePeople.B;

/**
 * The routes that show, send, change and end a person's login, with the two login-membership
 * switches, through their controllers with the real guard: enforced, nothing is read, sent, changed
 * or ended for a person the switch refuses; in log and off every route does what it does without the
 * switch.
 */
class LoginRoutesMembershipTest {

    private static final LocalDateTime FIRST = LocalDateTime.of(2023, 1, 10, 9, 0);
    private static final LocalDateTime SECOND = LocalDateTime.of(2023, 6, 1, 9, 0);

    private final UserService userService = mock(UserService.class);
    private final UserOperationService operations = mock(UserOperationService.class);
    private final LoginCutoffService cutoff = mock(LoginCutoffService.class);
    private InstitutePeople people;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        people = new InstitutePeople();
        people.role("teacher", A, "TEACHER");
        people.role("teacher-b", B, "TEACHER");
        people.role("learner", A, "STUDENT");
        // Removed from the institute with the status the member list writes, and a learner of B now.
        people.role("left", A, "STUDENT", "DELETE");
        people.role("left", B, "STUDENT");
        // Removed as well, and nowhere else: the institute may still have them enrolled.
        people.role("no-role-left", A, "STUDENT", "CANCEL");
        // A learner of A first, of B later.
        people.roleAt("shared", A, "STUDENT", "ACTIVE", FIRST);
        people.roleAt("shared", B, "STUDENT", "ACTIVE", SECOND);
        // One entry per id asked for, as the stored accounts would give.
        when(userService.getUsersCredentials(any())).thenAnswer(call -> ((List<String>) call.getArgument(0)).stream()
                .map(id -> new UserCredentials(id + "-name", id + "-pw", id, null)).collect(Collectors.toList()));
        when(userService.getUserCredentials(any(), any())).thenAnswer(call ->
                new UserCredentials(call.getArgument(0) + "-name", call.getArgument(0) + "-pw", call.getArgument(0), null));
    }

    @AfterEach
    void tearDown() {
        people.close();
    }

    private UserController users(Mode liveRows, Mode sharedAccounts) {
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard",
                people.accessGuard(Mode.OFF, liveRows, sharedAccounts));
        return controller;
    }

    private UserOperationController operations(Mode liveRows, Mode sharedAccounts) {
        UserOperationController controller = new UserOperationController();
        ReflectionTestUtils.setField(controller, "userOperationService", operations);
        ReflectionTestUtils.setField(controller, "loginCutoffService", cutoff);
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard",
                people.accessGuard(Mode.OFF, liveRows, sharedAccounts));
        return controller;
    }

    private static void refused(String sentence, Executable call) {
        VacademyException refusal = assertThrows(VacademyException.class, call);
        assertEquals(HttpStatus.FORBIDDEN, refusal.getStatus());
        assertEquals(sentence, refusal.getMessage());
    }

    private static UserCredentials newLogin(String userId) {
        UserCredentials body = new UserCredentials();
        body.setUserId(userId);
        body.setPassword("a-new-password");
        return body;
    }

    /** The answer of POST /user/users-credential as user id -> password, in the order sent. */
    private Map<String, String> listed(Mode liveRows, Mode sharedAccounts, String viewer, List<String> ids) {
        Map<String, String> byUser = new LinkedHashMap<>();
        for (UserCredentials login : users(liveRows, sharedAccounts)
                .getUsersCredentials(ids, InstitutePeople.caller(viewer)).getBody()) {
            byUser.put(login.getUserId(), login.getPassword());
        }
        return byUser;
    }

    // ---- a person whose row was removed and who is somewhere else now (live rows) -------------------

    @Test
    void theLoginOfARemovedPersonIsShownOnlyWhileTheRuleIsNotEnforced() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");

        refused("You cannot view this user's login details",
                () -> users(Mode.ENFORCE, Mode.OFF).getUserCredentials("left", teacher));
        verify(userService, never()).getUserCredentials(any(), any());
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsView viewer=teacher target=left"
                + " reason=row_not_live mode=enforce"), people.lines());

        people.forgetLines();
        assertEquals("left-pw", users(Mode.LOG, Mode.OFF).getUserCredentials("left", teacher).getBody().getPassword());
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsView viewer=teacher target=left"
                + " reason=row_not_live mode=log"), people.lines());

        people.forgetLines();
        assertEquals("left-pw", users(Mode.OFF, Mode.OFF).getUserCredentials("left", teacher).getBody().getPassword());
        assertEquals(List.of(), people.lines());

        // A learner of the institute is shown in every mode, and so is one without a live row anywhere.
        for (Mode mode : Mode.values()) {
            assertEquals("learner-pw", users(mode, Mode.OFF).getUserCredentials("learner", teacher).getBody().getPassword());
            assertEquals("no-role-left-pw",
                    users(mode, mode).getUserCredentials("no-role-left", teacher).getBody().getPassword());
        }
        assertEquals(List.of(), people.lines());
        refused("You cannot view this user's login details", () -> users(Mode.OFF, Mode.OFF)
                .getUserCredentials("no-role-left", InstitutePeople.caller("teacher-b")));
    }

    @Test
    void thePasswordOfARemovedPersonIsChangedOnlyWhileTheRuleIsNotEnforced() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        UserCredentials body = newLogin("left");
        when(operations.updateUserPassword(any(), any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn("done");

        refused("You cannot change this user's login details",
                () -> operations(Mode.ENFORCE, Mode.OFF).updatePassword(body, true, teacher));
        verifyNoInteractions(operations);
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=updatePassword viewer=teacher target=left"
                + " reason=row_not_live mode=enforce"), people.lines());

        people.forgetLines();
        assertEquals("done", operations(Mode.LOG, Mode.OFF).updatePassword(body, true, teacher).getBody());
        verify(operations, times(1)).updateUserPassword(same(body), same(teacher), org.mockito.ArgumentMatchers.eq(true));
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=updatePassword viewer=teacher target=left"
                + " reason=row_not_live mode=log"), people.lines());

        people.forgetLines();
        // The caller's choice not to notify reaches the service as it was sent.
        assertEquals("done", operations(Mode.OFF, Mode.OFF).updatePassword(body, false, teacher).getBody());
        verify(operations, times(1)).updateUserPassword(same(body), same(teacher), org.mockito.ArgumentMatchers.eq(false));
        assertEquals(List.of(), people.lines());

        UserCredentials ofALearner = newLogin("learner");
        for (Mode mode : Mode.values()) {
            assertEquals("done", operations(mode, Mode.OFF).updatePassword(ofALearner, true, teacher).getBody());
        }
        verify(operations, times(3)).updateUserPassword(same(ofALearner), same(teacher),
                org.mockito.ArgumentMatchers.eq(true));
        UserCredentials withoutALiveRow = newLogin("no-role-left");
        assertEquals("done", operations(Mode.ENFORCE, Mode.ENFORCE).updatePassword(withoutALiveRow, true, teacher).getBody());
        verify(operations, times(1)).updateUserPassword(same(withoutALiveRow), same(teacher),
                org.mockito.ArgumentMatchers.eq(true));
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theLoginsOfARemovedPersonAreEndedOnlyWhileTheRuleIsNotEnforced() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        List<String> ids = List.of("learner", "left");

        refused("You cannot change this user's login details",
                () -> operations(Mode.ENFORCE, Mode.OFF).endLogins(ids, teacher));
        // All or nothing: the learner's logins are not ended either.
        verifyNoInteractions(cutoff);
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher target=- withheld=1 of=2"
                + " reason=row_not_live mode=enforce"), people.lines());

        people.forgetLines();
        assertEquals(Map.of("ended", 2), operations(Mode.LOG, Mode.OFF).endLogins(ids, teacher).getBody());
        verify(cutoff, times(1)).endLogins("learner", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "teacher");
        verify(cutoff, times(1)).endLogins("left", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "teacher");
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher target=- withheld=1 of=2"
                + " reason=row_not_live mode=log"), people.lines());

        people.forgetLines();
        assertEquals(Map.of("ended", 2), operations(Mode.OFF, Mode.OFF).endLogins(ids, teacher).getBody());
        verify(cutoff, times(2)).endLogins("left", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "teacher");
        assertEquals(List.of(), people.lines());

        // The learner alone, enforced.
        assertEquals(Map.of("ended", 1), operations(Mode.ENFORCE, Mode.OFF).endLogins(List.of("learner"), teacher).getBody());
        verify(cutoff, times(3)).endLogins("learner", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "teacher");
        assertEquals(List.of(), people.lines());
    }

    @Test
    void endingLoginsRefusesInEveryModeForSomeoneWhoIsNotTheCallers() {
        CustomUserDetails teacher = InstitutePeople.caller("teacher");
        people.role("elsewhere", B, "STUDENT");
        for (Mode mode : Mode.values()) {
            refused("You cannot change this user's login details",
                    () -> operations(mode, mode).endLogins(List.of("learner", "elsewhere"), teacher));
        }
        verifyNoInteractions(cutoff);
        assertEquals(List.of(), people.lines());
    }

    @Test
    void theListOfLoginsLeavesARemovedPersonOutOnlyWhenEnforced() {
        List<String> ids = List.of("learner", "left", "no-role-left", "teacher");
        Map<String, String> withoutTheRule = Map.of("learner", "learner-pw", "left", "left-pw",
                "no-role-left", "no-role-left-pw", "teacher", "teacher-pw");

        assertEquals(Map.of("learner", "learner-pw", "no-role-left", "no-role-left-pw", "teacher", "teacher-pw"),
                listed(Mode.ENFORCE, Mode.OFF, "teacher", ids));
        assertEquals(withoutTheRule, listed(Mode.LOG, Mode.OFF, "teacher", ids));
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=teacher target=- withheld=1 of=3"
                        + " reason=row_not_live mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsList viewer=teacher target=- withheld=1 of=3"
                        + " reason=row_not_live mode=log"), people.lines());

        people.forgetLines();
        assertEquals(withoutTheRule, listed(Mode.OFF, Mode.OFF, "teacher", ids));
        assertEquals(List.of(), people.lines());
    }

    // ---- a person of two institutes (shared accounts) --------------------------------------------

    @Test
    void staffOfALaterInstituteAreRefusedTheSharedLoginOnlyWhenEnforced() {
        CustomUserDetails later = InstitutePeople.caller("teacher-b");
        CustomUserDetails first = InstitutePeople.caller("teacher");
        String line = "LOGIN_MEMBERSHIP_WOULD_REFUSE route=credentialsView viewer=teacher-b target=shared"
                + " reason=later_institute institutes=2 mode=";

        refused("You cannot view this user's login details",
                () -> users(Mode.OFF, Mode.ENFORCE).getUserCredentials("shared", later));
        verify(userService, never()).getUserCredentials(any(), any());
        assertEquals("shared-pw", users(Mode.OFF, Mode.LOG).getUserCredentials("shared", later).getBody().getPassword());
        assertEquals(List.of(line + "enforce", line + "log"), people.lines());

        people.forgetLines();
        assertEquals("shared-pw", users(Mode.OFF, Mode.OFF).getUserCredentials("shared", later).getBody().getPassword());
        // Staff of the institute the person joined first, in every mode.
        for (Mode mode : Mode.values()) {
            assertEquals("shared-pw", users(Mode.OFF, mode).getUserCredentials("shared", first).getBody().getPassword());
        }
        assertEquals(List.of(), people.lines());

        // The same for a new password and for ending the logins.
        UserCredentials body = newLogin("shared");
        refused("You cannot change this user's login details",
                () -> operations(Mode.OFF, Mode.ENFORCE).updatePassword(body, true, later));
        refused("You cannot change this user's login details",
                () -> operations(Mode.OFF, Mode.ENFORCE).endLogins(List.of("shared"), later));
        verifyNoInteractions(operations, cutoff);
        operations(Mode.OFF, Mode.LOG).updatePassword(body, true, later);
        operations(Mode.OFF, Mode.LOG).endLogins(List.of("shared"), later);
        verify(operations, times(1)).updateUserPassword(same(body), same(later), org.mockito.ArgumentMatchers.eq(true));
        verify(cutoff, times(1)).endLogins("shared", LoginCutoffService.LOGGED_OUT_EVERYWHERE, "teacher-b");
        assertEquals(List.of(
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=updatePassword viewer=teacher-b target=shared"
                        + " reason=later_institute institutes=2 mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher-b target=shared"
                        + " reason=later_institute institutes=2 mode=enforce",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=updatePassword viewer=teacher-b target=shared"
                        + " reason=later_institute institutes=2 mode=log",
                "LOGIN_MEMBERSHIP_WOULD_REFUSE route=endLogins viewer=teacher-b target=shared"
                        + " reason=later_institute institutes=2 mode=log"), people.lines());
    }

    // ---- logins sent to the people themselves (send-passwords) ----------------------------------------

    private static final String CANNOT_SEND = "You can't share these users' login details";

    /** The ids the route sends a login to, and what it answers: sent, failed. */
    private List<Object> sent(Mode liveRows, Mode sharedAccounts, String sender, List<String> ids) {
        List<String> mailed = new ArrayList<>();
        when(operations.shareUserPasswords(anyList(), any(CustomUserDetails.class))).thenAnswer(call -> {
            mailed.addAll(call.getArgument(0));
            return CredentialShareResult.builder().sent(mailed.size()).failed(0).message("sent").build();
        });
        CredentialShareResult answer = operations(liveRows, sharedAccounts)
                .sendUserPasswords(ids, InstitutePeople.caller(sender)).getBody();
        return List.of(mailed, answer.getSent(), answer.getFailed());
    }

    @Test
    void aRemovedPersonIsSentTheirLoginOnlyWhileTheRuleIsNotEnforced() {
        people.role("left-deleted", A, "STUDENT", "DELETED");
        List<String> ids = List.of("learner", "left", "teacher", "no-role-left", "left-deleted", "without-any-role");
        String line = "LOGIN_MEMBERSHIP_WOULD_REFUSE route=sendPasswords viewer=teacher target=- withheld=2 of=4"
                + " reason=row_not_live mode=";

        // The two are counted as people the login was not sent to; someone without any role row is sent theirs,
        // and so is a person of this institute without a live row anywhere. A row marked DELETED ties nobody to it.
        assertEquals(List.of(List.of("learner", "teacher", "no-role-left", "without-any-role"), 4, 2),
                sent(Mode.ENFORCE, Mode.OFF, "teacher", ids));
        assertEquals(List.of(line + "enforce"), people.lines());

        people.forgetLines();
        assertEquals(List.of(ids, 6, 0), sent(Mode.LOG, Mode.OFF, "teacher", ids));
        assertEquals(List.of(line + "log"), people.lines());

        people.forgetLines();
        assertEquals(List.of(ids, 6, 0), sent(Mode.OFF, Mode.OFF, "teacher", ids));
        assertEquals(List.of(), people.lines());

        // Alone: the answer the route gives when it may send to nobody.
        clearInvocations(operations);
        refused(CANNOT_SEND, () -> sent(Mode.ENFORCE, Mode.OFF, "teacher", List.of("left")));
        verify(operations, never()).shareUserPasswords(anyList(), any(CustomUserDetails.class));
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=sendPasswords viewer=teacher target=left"
                + " reason=row_not_live mode=enforce"), people.lines());
    }

    @Test
    void staffOfALaterInstituteSendTheSharedLoginOnlyWhileTheRuleIsNotEnforced() {
        people.role("learner-b", B, "STUDENT");
        String line = "LOGIN_MEMBERSHIP_WOULD_REFUSE route=sendPasswords viewer=teacher-b target=shared"
                + " reason=later_institute institutes=2 mode=";

        refused(CANNOT_SEND, () -> sent(Mode.OFF, Mode.ENFORCE, "teacher-b", List.of("shared")));
        assertEquals(List.of(List.of("shared"), 1, 0), sent(Mode.OFF, Mode.LOG, "teacher-b", List.of("shared")));
        assertEquals(List.of(line + "enforce", line + "log"), people.lines());

        people.forgetLines();
        assertEquals(List.of(List.of("shared"), 1, 0), sent(Mode.OFF, Mode.OFF, "teacher-b", List.of("shared")));
        assertEquals(List.of(), people.lines());

        assertEquals(List.of(List.of("learner-b"), 1, 1),
                sent(Mode.OFF, Mode.ENFORCE, "teacher-b", List.of("learner-b", "shared")));
        assertEquals(List.of("LOGIN_MEMBERSHIP_WOULD_REFUSE route=sendPasswords viewer=teacher-b target=- withheld=1 of=2"
                + " reason=later_institute mode=enforce"), people.lines());
    }

    @Test
    void theLoginsOfTheirPeopleAreSentInEveryMode() {
        // Staff who are a parent, or a learner, of the same institute; an admin of both; the person themselves.
        people.role("teacher-parent", A, "TEACHER");
        people.role("teacher-parent", A, "PARENT");
        people.role("author", A, "STUDENT");
        people.role("author", A, "CONTENT CREATOR");
        people.role("admin-ab", A, "ADMIN");
        people.role("admin-ab", B, "ADMIN");
        for (Mode mode : Mode.values()) {
            for (String sender : List.of("teacher", "teacher-parent", "author", "admin-ab")) {
                assertEquals(List.of(List.of("shared", "learner"), 2, 0),
                        sent(mode, mode, sender, List.of("shared", "learner")), sender + " in " + mode);
            }
            assertEquals(List.of(List.of("shared"), 1, 0), sent(mode, mode, "shared", List.of("shared")));
        }
        InstitutePeople.withPlatformAccounts(Set.of("platform"), () -> {
            for (Mode mode : Mode.values()) {
                assertEquals(List.of(List.of("left", "shared"), 2, 0),
                        sent(mode, mode, "platform", List.of("left", "shared")));
            }
        });
        assertEquals(List.of(), people.lines());
    }

    @Test
    void sendingLoginsReadsCreationTimesOnceForAllAndOnlyWithTheSwitchOn() {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            people.roleAt("both-" + i, A, "STUDENT", "ACTIVE", FIRST);
            people.roleAt("both-" + i, B, "STUDENT", "ACTIVE", SECOND);
            ids.add("both-" + i);
        }
        for (Mode mode : List.of(Mode.LOG, Mode.ENFORCE)) {
            clearInvocations(people.roleRows);
            assertEquals(List.of(ids, 20, 0), sent(mode, mode, "teacher", ids));
            // One read for the sender and one for each person, as without the rules.
            verify(people.roleRows, times(21)).findInstituteRolesByUserId(any());
            verify(people.roleRows, times(1)).findRoleRowTimesByUserIds(any());
            verifyNoMoreInteractions(people.roleRows);
        }
        clearInvocations(people.roleRows);
        assertEquals(List.of(ids, 20, 0), sent(Mode.OFF, Mode.OFF, "teacher", ids));
        verify(people.roleRows, times(21)).findInstituteRolesByUserId(any());
        verifyNoMoreInteractions(people.roleRows);
    }

    @Test
    void aFailedReadOfCreationTimesSendsTheLoginsInLog() {
        when(people.roleRows.findRoleRowTimesByUserIds(any())).thenThrow(new IllegalStateException("times unavailable"));
        assertEquals(List.of(List.of("shared"), 1, 0), sent(Mode.LOG, Mode.LOG, "teacher-b", List.of("shared")));
        assertEquals(List.of("LOGIN_MEMBERSHIP_CHECK_FAILED route=sendPasswords viewer=teacher-b"
                + " error=IllegalStateException mode=log"), people.lines());
        clearInvocations(operations);
        assertThrows(IllegalStateException.class,
                () -> sent(Mode.LOG, Mode.ENFORCE, "teacher-b", List.of("shared")));
        verify(operations, never()).shareUserPasswords(anyList(), any(CustomUserDetails.class));
    }

    // ---- what the list costs ------------------------------------------------------------------------

    @Test
    void theListOfLoginsReadsNoMorePerPersonInLogThanWithoutTheRules() {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            people.role("learner-" + i, A, "STUDENT");
            ids.add("learner-" + i);
        }
        Map<String, String> withoutTheRules = null;
        for (Mode mode : List.of(Mode.OFF, Mode.LOG)) {
            clearInvocations(people.roleRows, userService);
            Map<String, String> answer = listed(mode, mode, "teacher", ids);
            assertEquals(60, answer.size());
            // The viewer's rows, the rows of everyone listed, then the stored logins: three reads for sixty people.
            verify(people.roleRows, times(1)).findInstituteRolesByUserId("teacher");
            verify(people.roleRows, times(1)).findInstituteRolesByUserIds(any());
            verifyNoMoreInteractions(people.roleRows);
            verify(userService, times(1)).getUsersCredentials(anyList());
            verifyNoMoreInteractions(userService);
            if (withoutTheRules == null) {
                withoutTheRules = answer;
            }
            assertEquals(new ArrayList<>(withoutTheRules.entrySet()), new ArrayList<>(answer.entrySet()));
        }
        assertEquals(List.of(), people.lines());

        // Thirty of them also belong to the other institute, which they joined later: staff of the
        // first institute need one more read for the request, not one for each of them.
        for (int i = 0; i < 30; i++) {
            people.role("learner-" + i, B, "STUDENT");
        }
        clearInvocations(people.roleRows, userService);
        assertEquals(withoutTheRules, listed(Mode.LOG, Mode.LOG, "teacher", ids));
        verify(people.roleRows, times(1)).findInstituteRolesByUserId("teacher");
        verify(people.roleRows, times(1)).findInstituteRolesByUserIds(any());
        verify(people.roleRows, times(1)).findRoleRowTimesByUserIds(any());
        verifyNoMoreInteractions(people.roleRows);
        verify(userService, times(1)).getUsersCredentials(anyList());
        assertEquals(List.of(), people.lines());
    }

    // ---- the list one of our services asks for a named viewer -----------------------------------------

    @Test
    void theListForANamedViewerFollowsItsOwnSwitch() {
        List<String> ids = List.of("learner", "left", "no-role-left");
        Map<String, String> withPasswords = Map.of("learner", "learner-pw", "left", "left-pw",
                "no-role-left", "no-role-left-pw");
        Map<String, String> removedWithout = new LinkedHashMap<>(withPasswords);
        removedWithout.put("left", null);

        // In log the rule changes nothing whichever way the list's own switch stands.
        for (String listMode : List.of("log", "enforce")) {
            assertEquals(withPasswords, viewerList(Mode.LOG, listMode, ids));
            assertEquals(withPasswords, viewerList(Mode.OFF, listMode, ids));
        }
        // Enforced, the removed person's password is withheld where the list withholds at all.
        assertEquals(removedWithout, viewerList(Mode.ENFORCE, "enforce", ids));
        assertEquals(withPasswords, viewerList(Mode.ENFORCE, "log", ids));
    }

    private Map<String, String> viewerList(Mode liveRows, String listLoginsMode, List<String> ids) {
        UserController controller = users(liveRows, Mode.OFF);
        ReflectionTestUtils.setField(controller, "listLoginsMode", listLoginsMode);
        Map<String, String> byUser = new LinkedHashMap<>();
        for (UserCredentials login : controller.getUsersCredentials(ids, "teacher").getBody()) {
            byUser.put(login.getUserId(), login.getPassword());
        }
        return byUser;
    }

    // ---- the institute joined first, after a save on user-details/update (shared accounts) --------

    /** The Teams screen's save, through its controller and the service behind it. */
    private void saveRoles(String caller, String target, List<String> add, List<String> removeRows) {
        UserDetailController controller = new UserDetailController();
        ReflectionTestUtils.setField(controller, "userService", people.userService());
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard",
                people.accessGuard(Mode.ENFORCE, Mode.ENFORCE, Mode.ENFORCE));
        ReflectionTestUtils.setField(controller, "adminRoleGrantGuard", people.grantGuard(Mode.ENFORCE));
        UserTopLevelDto body = new UserTopLevelDto();
        body.setAddUserRoleRequest(add);
        body.setDeleteUserRoleRequest(removeRows);
        people.inOneSave(() -> assertEquals("Done",
                controller.updateUserDetails(InstitutePeople.caller(caller), body, target, A).getBody()));
    }

    private void isShownToTheStaffOfAOnly(String target) {
        assertEquals(target + "-pw", users(Mode.ENFORCE, Mode.ENFORCE)
                .getUserCredentials(target, InstitutePeople.caller("teacher")).getBody().getPassword());
        refused("You cannot view this user's login details", () -> users(Mode.ENFORCE, Mode.ENFORCE)
                .getUserCredentials(target, InstitutePeople.caller("teacher-b")));
    }

    @Test
    void anInstituteStaysTheFirstWhenItsStaffReplaceThePersonsOnlyRole() {
        String asLearner = people.roleAt("moved", A, "STUDENT", "ACTIVE", FIRST);
        String inB = people.roleAt("moved", B, "STUDENT", "ACTIVE", SECOND);
        isShownToTheStaffOfAOnly("moved");

        saveRoles("teacher", "moved", List.of("PARENT"), List.of(asLearner));

        List<String> rows = people.rowsHeldBy("moved");
        assertEquals(List.of(asLearner + " " + A + " STUDENT DELETED", inB + " " + B + " STUDENT ACTIVE"),
                rows.subList(0, 2));
        assertEquals(3, rows.size());
        assertTrue(rows.get(2).endsWith(" " + A + " PARENT ACTIVE"), rows.get(2));
        isShownToTheStaffOfAOnly("moved");
    }

    @Test
    void anInstituteStaysTheFirstWhenItsStaffRemoveTheOlderOfTwoRoles() {
        String older = people.roleAt("moved", A, "STUDENT", "ACTIVE", FIRST);
        people.roleAt("moved", B, "STUDENT", "ACTIVE", SECOND);
        people.role("moved", A, "PARENT");
        isShownToTheStaffOfAOnly("moved");

        saveRoles("teacher", "moved", List.of(), List.of(older));

        assertTrue(people.rowsHeldBy("moved").contains(older + " " + A + " STUDENT DELETED"));
        isShownToTheStaffOfAOnly("moved");
    }
}
