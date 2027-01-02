package vacademy.io.admin_core_service.features.learner.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.INSTITUTE;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.MODES;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.OTHER_INSTITUTE;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.allowlist;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.clientId;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.failedLine;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.principal;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.refusedLine;

/**
 * GET /admin-core-service/admin/learner-portal/v1/send-cred, from the controller down to the
 * send, with the three values of security.credential-sends.mode. The real guard, validator and
 * role-row test run.
 */
class LearnerPortalSendCredRouteTest {

    private static final String ROUTE = CredentialSendGuard.LEARNER_PORTAL_SEND_CRED;
    private static final String NOT_OF_THE_INSTITUTE = "This person does not belong to this institute";
    private static final String NOT_TO_BE_SEEN = "You cannot send this person's login details";
    private static final String STAFF = "staff-1";
    private static final String LEARNER = "learner-1";
    private static final String OTHER_LEARNER = "learner-b";
    private static final String PACKAGE = "package-1";

    private CredentialSendFixture fx;
    private LearnerPortalAccessService portal;
    private CustomUserDetails teacher;

    @BeforeEach
    void setUp() {
        fx = new CredentialSendFixture();
        portal = mock(LearnerPortalAccessService.class);
        when(portal.sendCredForLMS(eq(INSTITUTE), any(), anyString())).thenReturn(true);

        teacher = fx.member(STAFF, "TEACHER");
        // A learner of the institute, and a learner of another institute with nothing in this one.
        fx.storedLogin(LEARNER, "stored-pw");
        fx.onRecordIn(LEARNER, INSTITUTE);
        fx.role(LEARNER, INSTITUTE, "STUDENT");
        fx.storedLogin(OTHER_LEARNER, "their-pw");
        fx.onRecordIn(OTHER_LEARNER, OTHER_INSTITUTE);
        fx.role(OTHER_LEARNER, OTHER_INSTITUTE, "STUDENT");
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    private Boolean send(String mode, CustomUserDetails caller, String userId, String packageId) {
        return new LearnerPortalAccessController(portal, fx.guard(mode))
                .sendLearnerPortalCred(caller, INSTITUTE, packageId, userId).getBody();
    }

    /** Forgets what was called and written so far; what auth-service and the send answer stays. */
    private void startAgain() {
        clearInvocations(fx.authService, fx.records, portal);
        fx.clearLines();
    }

    /** Sent with every value, with a package (a workflow may send it) and without; no line is written. */
    private void assertSent(CustomUserDetails caller, String person) {
        for (String mode : MODES) {
            for (String packageId : Arrays.asList(null, PACKAGE)) {
                startAgain();
                assertEquals(Boolean.TRUE, send(mode, caller, person, packageId), person + " " + mode);
                verify(portal).sendCredForLMS(INSTITUTE, packageId, person);
                assertEquals(List.of(), fx.written(), person + " " + mode);
            }
        }
    }

    /**
     * off sends and writes nothing; log sends and writes one line for each of {@code reasons};
     * enforce answers 403 with {@code sentence}, sends nothing and writes the first of them.
     */
    private void assertRefused(CustomUserDetails caller, String person, String sentence, String... reasons) {
        String user = caller.getUserId();
        for (String packageId : Arrays.asList(null, PACKAGE)) {
            startAgain();
            assertEquals(Boolean.TRUE, send("off", caller, person, packageId));
            verify(portal).sendCredForLMS(INSTITUTE, packageId, person);
            verifyNoInteractions(fx.records, fx.authService);
            assertEquals(List.of(), fx.written());

            startAgain();
            assertEquals(Boolean.TRUE, send("log", caller, person, packageId));
            verify(portal).sendCredForLMS(INSTITUTE, packageId, person);
            assertEquals(Arrays.stream(reasons).map(r -> refusedLine(ROUTE, user, person, r, "log")).toList(),
                    fx.written());

            startAgain();
            ForbiddenException refused = assertThrows(ForbiddenException.class,
                    () -> send("enforce", caller, person, packageId));
            assertEquals(sentence, refused.getMessage());
            assertEquals(List.of(refusedLine(ROUTE, user, person, reasons[0], "enforce")), fx.written());
            verifyNoInteractions(portal);
        }
    }

    // ---- a rightful request -------------------------------------------------------------------

    @Test
    @DisplayName("staff send a learner of the institute their login details, with every value")
    void staffSendALearnerOfTheInstituteTheirLogin() {
        assertSent(teacher, LEARNER);

        // log and enforce ask whether the caller may see the login; it is not read otherwise.
        startAgain();
        send("enforce", teacher, LEARNER, null);
        verify(fx.authService).getUsersCredentialsForViewer(List.of(LEARNER), STAFF);
        verifyNoMoreInteractions(fx.authService);
    }

    @Test
    @DisplayName("a guardian for a teacher, colleagues for an admin: people the institute knows by a role only")
    void peopleKnownByTheirRole() {
        fx.storedLogin("guardian-1", "guardian-pw");
        fx.role("guardian-1", INSTITUTE, "PARENT");
        assertSent(teacher, "guardian-1");

        fx.storedLogin("desk-9", "desk-pw");
        fx.role("desk-9", INSTITUTE, "FRONT_DESK");
        assertSent(fx.member("admin-1", "ADMIN"), "desk-9");
    }

    @Test
    @DisplayName("a lead of the institute who holds no role anywhere, and a learner with no stored password")
    void aLeadAndAPersonWithoutAStoredPassword() {
        fx.storedLogin("lead-1", "lead-pw");
        fx.onRecordIn("lead-1", INSTITUTE);
        assertSent(teacher, "lead-1");

        fx.storedLogin(LEARNER, null);
        assertSent(teacher, LEARNER);
    }

    // ---- the person ---------------------------------------------------------------------------

    @Test
    @DisplayName("a person of another institute: enforce sends nothing; log and off send")
    void aPersonOfAnotherInstitute() {
        // enforce: auth-service is asked for the person's roles and for nothing else.
        assertThrows(ForbiddenException.class, () -> send("enforce", teacher, OTHER_LEARNER, PACKAGE));
        verify(fx.authService).getRoleMembershipsStrict(OTHER_LEARNER);
        verifyNoMoreInteractions(fx.authService);

        // Both rules look at the person: not of this institute, and of one where the caller is no staff.
        assertRefused(teacher, OTHER_LEARNER, NOT_OF_THE_INSTITUTE, "not_member", "login_withheld");
    }

    @Test
    @DisplayName("a person the institute knows by a lead profile only is not of the institute")
    void aPersonKnownByALeadProfileOnly() {
        fx.storedLogin("visitor-1", "visitor-pw");
        fx.onlyALeadProfileIn("visitor-1", INSTITUTE);
        assertRefused(teacher, "visitor-1", NOT_OF_THE_INSTITUTE, "not_member");
    }

    // ---- the login ----------------------------------------------------------------------------

    @Test
    @DisplayName("a staff member's login is not a teacher's to send; nor is one of a person with a role elsewhere only")
    void aLoginTheCallerMayNotSee() {
        fx.storedLogin("desk-9", "desk-pw");
        fx.role("desk-9", INSTITUTE, "FRONT_DESK");
        assertRefused(teacher, "desk-9", NOT_TO_BE_SEEN, "login_withheld");

        fx.storedLogin("lead-2", "lead-pw");
        fx.onRecordIn("lead-2", INSTITUTE);
        fx.role("lead-2", OTHER_INSTITUTE, "STUDENT");
        assertRefused(teacher, "lead-2", NOT_TO_BE_SEEN, "login_withheld");
    }

    @Test
    @DisplayName("auth-service does not answer for the caller: log sends and writes it, enforce answers 503")
    void theLoginCannotBeChecked() {
        doThrow(new IllegalStateException("no answer")).when(fx.authService)
                .getUsersCredentialsForViewer(anyList(), anyString());

        assertEquals(Boolean.TRUE, send("log", teacher, LEARNER, null));
        verify(portal).sendCredForLMS(INSTITUTE, null, LEARNER);
        assertEquals(List.of(failedLine(ROUTE, STAFF, LEARNER, "IllegalStateException", "log")), fx.written());

        startAgain();
        VacademyException answer = assertThrows(VacademyException.class,
                () -> send("enforce", teacher, LEARNER, null));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
        assertEquals(List.of(failedLine(ROUTE, STAFF, LEARNER, "IllegalStateException", "enforce")), fx.written());
        verifyNoInteractions(portal);
    }

    // ---- the caller ---------------------------------------------------------------------------

    @Test
    @DisplayName("a platform super admin sends for any person, with every value")
    void aPlatformSuperAdminSendsForAnyPerson() {
        CustomUserDetails operator = principal("operator-1");
        clientId(null);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            assertSent(operator, OTHER_LEARNER);
        }
    }

    /**
     * A caller who is not staff of the institute: off and log send, enforce answers 403 before
     * anything is looked up. {@code more}: what the later rules write besides, with log.
     */
    private void assertSendIsForStaff(CustomUserDetails caller, String... more) {
        String user = caller.getUserId();

        startAgain();
        assertEquals(Boolean.TRUE, send("off", caller, LEARNER, null));
        verify(portal).sendCredForLMS(INSTITUTE, null, LEARNER);
        assertEquals(List.of(), fx.written());

        startAgain();
        assertEquals(Boolean.TRUE, send("log", caller, LEARNER, null));
        verify(portal).sendCredForLMS(INSTITUTE, null, LEARNER);
        assertEquals(refusedLine(ROUTE, user, LEARNER, "not_staff", "log"), fx.written().get(0));
        assertEquals(Arrays.stream(more).map(r -> refusedLine(ROUTE, user, LEARNER, r, "log")).toList(),
                fx.written().subList(1, fx.written().size()));

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> send("enforce", caller, LEARNER, null));
        assertEquals("Only staff of this institute can do this", refused.getMessage());
        assertEquals(List.of(refusedLine(ROUTE, user, LEARNER, "not_staff", "enforce")), fx.written());
        verifyNoInteractions(fx.authService, fx.records, portal);
        verify(portal, never()).sendCredForLMS(any(), any(), any());
    }

    @Test
    @DisplayName("a learner, and a learner who holds TEACHER from sign-up, do not send")
    void aLearnerWithASelfAssignedTeacherRoleIsNotStaff() {
        assertSendIsForStaff(fx.member("learner-2", "STUDENT"), "login_withheld");

        fx.validator.active(INSTITUTE, "learner-3", "STUDENT", "TEACHER");
        assertSendIsForStaff(fx.member("learner-3", "STUDENT", "TEACHER"), "login_withheld");
    }

    @Test
    @DisplayName("staff signed in to another institute do not send in this one")
    void staffOfAnotherInstitute() {
        clientId(OTHER_INSTITUTE);
        fx.role("teacher-2", OTHER_INSTITUTE, "TEACHER");
        assertSendIsForStaff(principal("teacher-2", "TEACHER"), "login_withheld");
        // Works in the institute named as well: only the staff rule stops them.
        assertSendIsForStaff(fx.member("teacher-3", "TEACHER"));
    }

    @Test
    @DisplayName("an admin and a custom role pass as staff; one next to a learner role only if the login is given")
    void aCustomRoleOfTheInstituteIsStaff() {
        assertSent(fx.member("admin-1", "ADMIN"), LEARNER);
        assertSent(fx.member("desk-1", "FRONT_DESK"), LEARNER);

        CustomUserDetails desk = fx.member("desk-3", "STUDENT", "FRONT_DESK");
        fx.validator.active(INSTITUTE, "desk-3", "STUDENT", "FRONT_DESK");
        assertRefused(desk, LEARNER, NOT_TO_BE_SEEN, "login_withheld");
        when(fx.authService.getUsersCredentialsForViewer(List.of(LEARNER), "desk-3"))
                .thenReturn(List.of(CredentialSendFixture.login(LEARNER, "stored-pw")));
        assertSent(desk, LEARNER);
        verify(portal, times(1)).sendCredForLMS(INSTITUTE, PACKAGE, LEARNER);
    }
}
