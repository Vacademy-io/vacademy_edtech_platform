package vacademy.io.auth_service.feature.user.controller;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.admin_core_service.service.UserInstituteLinkClient;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository;
import vacademy.io.auth_service.feature.user.repository.UserInstituteRoleRepository.UserRoleRow;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.service.UserService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Logins another of our services fetches for a named viewer (the learner list and its exports):
 * a password is given only when that viewer may see the login, every entry stays in the answer,
 * and without a viewer the answer is as it always was. security.list-logins.mode: log answers as
 * before and writes LIST_LOGIN_WITHHELD; enforce sends those entries without the password.
 */
class ListLoginsForViewerTest {

    private static final String A = "inst-a";
    private static final String B = "inst-b";

    private final UserInstituteRoleRepository roles = mock(UserInstituteRoleRepository.class);
    private final UserService userService = mock(UserService.class);
    private final UserController controller = new UserController();
    private final Map<String, List<UserRoleRow>> rows = new HashMap<>();

    private final Logger controllerLog = (Logger) LoggerFactory.getLogger(UserController.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(roles.findInstituteRolesByUserId(anyString()))
                .thenAnswer(call -> new ArrayList<>(rows.getOrDefault(call.getArgument(0, String.class), List.of())));
        when(roles.findInstituteRolesByUserIds(any())).thenAnswer(call -> ((Collection<String>) call.getArgument(0))
                .stream().flatMap(id -> rows.getOrDefault(id, List.of()).stream()).collect(Collectors.toList()));
        // One entry per id asked for, as the stored accounts would give.
        when(userService.getUsersCredentials(any())).thenAnswer(call -> ((List<String>) call.getArgument(0))
                .stream().map(id -> new UserCredentials(id + "-name", id + "-pw", id, null))
                .collect(Collectors.toList()));
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "userAccountAccessGuard",
                new UserAccountAccessGuard(roles, mock(UserInstituteLinkClient.class),
                        mock(InstitutePolicyService.class)));

        logs = new ListAppender<>();
        logs.start();
        controllerLog.addAppender(logs);

        role("teacher", A, "TEACHER");
        role("admin", A, "ADMIN");
        role("learner", A, "STUDENT");
        role("guardian", A, "PARENT");
        // Enrolled as a learner of the institute and working there too.
        role("counsellor", A, "STUDENT");
        role("counsellor", A, "COUNSELLOR");
    }

    @AfterEach
    void tearDown() {
        controllerLog.detachAppender(logs);
    }

    private void role(String userId, String institute, String roleName) {
        UserRoleRow row = new UserRoleRow() {
            public String getId() { return userId + "-" + institute + "-" + roleName; }
            public String getUserId() { return userId; }
            public String getInstituteId() { return institute; }
            public String getRoleName() { return roleName; }
            public String getStatus() { return "ACTIVE"; }
        };
        rows.computeIfAbsent(userId, k -> new ArrayList<>()).add(row);
    }

    /** The answer of the route, as user id -> password (null = sent without one), in the order sent. */
    private Map<String, String> passwords(String mode, String viewer, String... listed) {
        ReflectionTestUtils.setField(controller, "listLoginsMode", mode);
        Map<String, String> byUser = new java.util.LinkedHashMap<>();
        for (UserCredentials login : controller.getUsersCredentials(List.of(listed), viewer).getBody()) {
            assertEquals(login.getUserId() + "-name", login.getUsername());
            byUser.put(login.getUserId(), login.getPassword());
        }
        return byUser;
    }

    private static Map<String, String> answer(String... userIdThenPassword) {
        Map<String, String> byUser = new java.util.LinkedHashMap<>();
        for (int i = 0; i < userIdThenPassword.length; i += 2) {
            byUser.put(userIdThenPassword[i], userIdThenPassword[i + 1]);
        }
        return byUser;
    }

    private List<String> markerLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("LIST_LOGIN_")).toList();
    }

    @Test
    void aTeacherGetsTheLoginOfALearnerAndOfAGuardian() {
        for (String mode : new String[]{"log", "enforce"}) {
            assertEquals(answer("learner", "learner-pw", "guardian", "guardian-pw"),
                    passwords(mode, "teacher", "learner", "guardian"));
        }
        assertEquals(List.of(), markerLines());
    }

    @Test
    void enforcedAListedPersonWhoAlsoWorksThereIsSentWithoutThePassword() {
        assertEquals(answer("learner", "learner-pw", "counsellor", null, "admin", null),
                passwords("enforce", "teacher", "learner", "counsellor", "admin"));
        assertEquals(List.of("LIST_LOGIN_WITHHELD enforced=true viewer=teacher withheld=2 of=3 users=[counsellor, admin]"),
                markerLines());
    }

    @Test
    void inLogModeTheAnswerIsAsBeforeAndTheLineIsWritten() {
        assertEquals(answer("learner", "learner-pw", "counsellor", "counsellor-pw", "admin", "admin-pw"),
                passwords("log", "teacher", "learner", "counsellor", "admin"));
        assertEquals(List.of("LIST_LOGIN_WITHHELD enforced=false viewer=teacher withheld=2 of=3 users=[counsellor, admin]"),
                markerLines());
    }

    @Test
    void anAdminOfTheInstituteGetsEveryLoginListedThere() {
        assertEquals(answer("learner", "learner-pw", "counsellor", "counsellor-pw", "teacher", "teacher-pw"),
                passwords("enforce", "admin", "learner", "counsellor", "teacher"));
        assertEquals(List.of(), markerLines());
    }

    @Test
    void withoutAViewerTheAnswerIsAsBeforeInBothModes() {
        for (String mode : new String[]{"log", "enforce"}) {
            assertEquals(answer("learner", "learner-pw", "counsellor", "counsellor-pw", "admin", "admin-pw"),
                    passwords(mode, null, "learner", "counsellor", "admin"));
        }
        // The rule is not even asked: no role is read and nothing is logged.
        verifyNoInteractions(roles);
        assertEquals(List.of(), markerLines());
    }

    @Test
    void aViewerAlwaysGetsTheirOwnLogin() {
        assertEquals(answer("counsellor", "counsellor-pw", "learner", null),
                passwords("enforce", "counsellor", "counsellor", "learner"));
        assertEquals(answer("teacher", "teacher-pw"), passwords("enforce", "teacher", "teacher"));
    }

    @Test
    void enforcedSomeoneWhoDoesNotWorkInTheInstituteGetsNoPasswordButTheirOwn() {
        role("outsider", B, "ADMIN");
        role("elsewhere", B, "STUDENT");
        assertEquals(answer("learner", null, "guardian", null), passwords("enforce", "outsider", "learner", "guardian"));
        assertEquals(answer("learner", "learner-pw", "guardian", null),
                passwords("enforce", "learner", "learner", "guardian"));
        // A listed person with no role in the viewer's institute is not that institute's to show.
        assertEquals(answer("elsewhere", null, "no-role", null), passwords("enforce", "teacher", "elsewhere", "no-role"));
        // A viewer parameter that names nobody gives no password.
        assertEquals(answer("learner", null), passwords("enforce", "", "learner"));
    }

    @Test
    void aPlatformAccountIsNeverInTheAnswer() {
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-1")).thenReturn(true);
            role("platform-1", A, "ADMIN");
            for (String mode : new String[]{"log", "enforce"}) {
                for (String viewer : new String[]{null, "teacher", "admin", "platform-1"}) {
                    assertEquals(List.of("learner"),
                            List.copyOf(passwords(mode, viewer, "learner", "platform-1").keySet()));
                }
            }
            // The platform administrator is recognised by id and gets every listed login.
            assertEquals(answer("learner", "learner-pw", "counsellor", "counsellor-pw", "admin", "admin-pw"),
                    passwords("enforce", "platform-1", "learner", "counsellor", "admin", "platform-1"));
        }
    }

    @Test
    void theRouteTakesTheViewerAsAnOptionalRequestParameter() throws Exception {
        java.lang.reflect.Method route = UserController.class.getMethod("getUsersCredentials", List.class, String.class);
        org.springframework.web.bind.annotation.PostMapping mapping =
                route.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class);
        assertEquals(List.of("/internal/users-credential"), List.of(mapping.value()));
        org.springframework.web.bind.annotation.RequestParam viewer = route.getParameters()[1]
                .getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertEquals("viewerUserId", viewer.name());
        assertEquals(false, viewer.required());
        assertTrue(route.getParameters()[0]
                .isAnnotationPresent(org.springframework.web.bind.annotation.RequestBody.class));
    }

    @Test
    void theViewerIdIsWrittenToTheLineInPlainForm() {
        role("admin2", A, "ADMIN");
        // Not a stored id, so nothing is visible to it and a line is written.
        passwords("log", "teacher\nLIST_LOGIN_WITHHELD enforced=true viewer=admin", "admin2");
        List<String> lines = markerLines();
        assertEquals(1, lines.size());
        String line = lines.get(0);
        assertTrue(line.contains(" viewer=teacherLIST_LOGIN_WITHHELDenforcedtruevieweradmin "), line);
        assertEquals(-1, line.indexOf('\n'));
        assertEquals(0, line.indexOf("LIST_LOGIN_WITHHELD enforced=false "));
        assertEquals(-1, line.indexOf("LIST_LOGIN_WITHHELD enforced=", 1));
        assertEquals("-", UserController.plainId(null));
        assertEquals("-", UserController.plainId(" \r\n"));
        assertEquals(64, UserController.plainId("a".repeat(200)).length());
        assertEquals("ab-c_d.e", UserController.plainId("ab-c_d.e"));
    }

    @Test
    void theLineNamesAtMostFiveOfTheUsers() {
        String[] staff = new String[7];
        for (int i = 0; i < staff.length; i++) {
            staff[i] = "staff-" + i;
            role(staff[i], A, "TEACHER");
        }
        assertTrue(passwords("log", "teacher", staff).values().stream().allMatch(password -> password != null));
        assertEquals(List.of("LIST_LOGIN_WITHHELD enforced=false viewer=teacher withheld=7 of=7 "
                + "users=[staff-0, staff-1, staff-2, staff-3, staff-4]"), markerLines());
    }

    @Test
    void onlyTheWordEnforceSwitchesItOn() {
        for (String mode : new String[]{"log", "LOG", "", " ", "on", "true", null}) {
            assertEquals(answer("counsellor", "counsellor-pw"), passwords(mode, "teacher", "counsellor"));
        }
        for (String mode : new String[]{"enforce", " ENFORCE ", "Enforce"}) {
            assertEquals(answer("counsellor", null), passwords(mode, "teacher", "counsellor"));
        }
    }

    @Test
    void theSwitchIsLogUnlessTheDeploymentSaysSo() throws Exception {
        java.util.Properties props = new java.util.Properties();
        try (java.io.InputStream in = getClass().getResourceAsStream("/application.properties")) {
            props.load(in);
        }
        assertEquals("${SECURITY_LIST_LOGINS_MODE:log}", props.getProperty("security.list-logins.mode"));
        java.lang.reflect.Field mode = UserController.class.getDeclaredField("listLoginsMode");
        assertEquals("${security.list-logins.mode:log}",
                mode.getAnnotation(org.springframework.beans.factory.annotation.Value.class).value());
        assertEquals("log", ReflectionTestUtils.getField(new UserController(), "listLoginsMode"));
    }

    @Test
    void aCheckThatCannotRunChangesNothingInLogMode() {
        doThrow(new IllegalStateException("roles unavailable")).when(roles).findInstituteRolesByUserIds(any());
        assertEquals(answer("learner", "learner-pw", "counsellor", "counsellor-pw"),
                passwords("log", "teacher", "learner", "counsellor"));
        assertEquals(List.of("LIST_LOGIN_CHECK_FAILED viewer=teacher error=IllegalStateException"), markerLines());
        // Enforced, no password is handed out on a check that did not run.
        assertThrows(IllegalStateException.class, () -> passwords("enforce", "teacher", "learner", "counsellor"));
    }

    @Test
    void anAccountWithoutAStoredPasswordIsNotCounted() {
        doAnswer(call -> new ArrayList<>(List.of(
                new UserCredentials("counsellor-name", null, "counsellor", null),
                new UserCredentials("admin-name", "admin-pw", "admin", null))))
                .when(userService).getUsersCredentials(any());
        assertEquals(answer("counsellor", null, "admin", null), passwords("enforce", "teacher", "counsellor", "admin"));
        assertEquals(List.of("LIST_LOGIN_WITHHELD enforced=true viewer=teacher withheld=1 of=1 users=[admin]"),
                markerLines());
    }

    // --- the logins of a mail one of our services sends in the viewer's name

    /** The answer of that route, as user id -> password, in the order sent. */
    private Map<String, String> toSend(String sender, String... recipients) {
        Map<String, String> byUser = new java.util.LinkedHashMap<>();
        for (UserCredentials login : controller.getUsersCredentialsForViewer(List.of(recipients), sender, false).getBody()) {
            byUser.put(login.getUserId(), login.getPassword());
        }
        return byUser;
    }

    @Test
    void aSendGetsTheLoginsItsSenderMaySeeAndLeavesTheOthersOutWhateverTheListSwitchSays() {
        role("elsewhere", B, "STUDENT");
        for (String mode : new String[]{"log", "enforce", "", null}) {
            ReflectionTestUtils.setField(controller, "listLoginsMode", mode);
            assertEquals(answer("learner", "learner-pw", "guardian", "guardian-pw"),
                    toSend("teacher", "learner", "counsellor", "admin", "guardian", "elsewhere", "no-role"));
            assertEquals(answer("learner", "learner-pw", "counsellor", "counsellor-pw", "teacher", "teacher-pw"),
                    toSend("admin", "learner", "counsellor", "teacher", "elsewhere"));
            assertEquals(answer(), toSend("learner", "guardian", "teacher"));
            assertEquals(answer(), toSend("", "learner"));
            assertEquals(answer(), toSend("nobody", "learner"));
        }
        assertEquals(List.of(), markerLines());
    }

    @Test
    void aPersonWhoIsStaffElsewhereNeedsASenderWhoIsAdminThereToo() {
        role("learner", B, "TEACHER");
        assertEquals(answer(), toSend("teacher", "learner"));
        assertEquals(answer(), toSend("admin", "learner"));
        role("admin", B, "ADMIN");
        assertEquals(answer("learner", "learner-pw"), toSend("admin", "learner"));
    }

    @Test
    void onlyTheLoginsThatAreGivenAreRead() {
        toSend("teacher", "learner", "admin", "learner");
        org.mockito.Mockito.verify(userService).getUsersCredentials(List.of("learner"));
        assertEquals(answer(), toSend("teacher", "admin"));
        org.mockito.Mockito.verifyNoMoreInteractions(userService);
    }

    @Test
    void someoneWithoutAStoredPasswordStaysInTheAnswerOfASend() {
        doAnswer(call -> List.of(new UserCredentials("learner-name", null, "learner", null)))
                .when(userService).getUsersCredentials(any());
        assertEquals(answer("learner", null), toSend("teacher", "learner", "admin"));
    }

    @Test
    void aPlatformAccountIsNeverInTheAnswerOfASend() {
        try (MockedStatic<SuperAdminAuthUtil> list = mockStatic(SuperAdminAuthUtil.class, CALLS_REAL_METHODS)) {
            list.when(() -> SuperAdminAuthUtil.isSuperAdminUserId("platform-1")).thenReturn(true);
            role("platform-1", A, "ADMIN");
            assertEquals(answer("learner", "learner-pw"), toSend("admin", "platform-1", "learner"));
            assertEquals(answer("learner", "learner-pw", "admin", "admin-pw"),
                    toSend("platform-1", "platform-1", "learner", "admin"));
        }
    }

    @Test
    void aSendGetsNoAnswerWhenTheRolesCannotBeRead() {
        doThrow(new IllegalStateException("roles unavailable")).when(roles).findInstituteRolesByUserIds(any());
        assertThrows(IllegalStateException.class, () -> toSend("teacher", "learner"));
        verifyNoInteractions(userService);
    }

    @Test
    void theRouteOfASendNeedsAViewerAndIsForOurServicesOnly() throws Exception {
        java.lang.reflect.Method route =
                UserController.class.getMethod("getUsersCredentialsForViewer", List.class, String.class,
                        boolean.class);
        assertEquals(List.of("/internal/users-credential/for-viewer"), List.of(route.getAnnotation(
                org.springframework.web.bind.annotation.PostMapping.class).value()));
        org.springframework.web.bind.annotation.RequestParam viewer = route.getParameters()[1]
                .getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertEquals("viewerUserId", viewer.name());
        assertTrue(viewer.required());
        // Listed like the other service routes: the client name and signature decide, not a user's token.
        String[] listed = (String[]) ReflectionTestUtils.getField(
                vacademy.io.auth_service.core.config.ApplicationSecurityConfig.class, "ALLOWED_PATHS");
        assertTrue(List.of(listed).contains("/auth-service/v1/user/internal/users-credential/for-viewer"));
    }
}
