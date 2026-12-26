package vacademy.io.admin_core_service.features.learner_credentials.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.tracing.RequestIds;

import java.io.InputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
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
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.login;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.principal;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.refusedLine;

/**
 * {@link CredentialSendGuard} rule by rule, with the three values of
 * security.credential-sends.mode: who is staff of the named institute, who belongs to it, whose
 * template may be used, and whose login auth-service gives to the staff member who asks. The real
 * validator and the real role-row test run; auth-service and the record lookup are mocked.
 */
class CredentialSendGuardTest {

    private static final String ROUTE = CredentialSendGuard.LEARNER_CREDENTIALS_SEND;
    private static final String STAFF = "staff-1";
    private static final String PERSON = "person-1";
    private static final String TEMPLATE = "template-1";

    private CredentialSendFixture fx;
    private CustomUserDetails teacher;

    @BeforeEach
    void setUp() {
        fx = new CredentialSendFixture();
        teacher = fx.member(STAFF, "TEACHER");
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    // ---- the switch -------------------------------------------------------------------------

    @Test
    @DisplayName("the value in use is written once when the guard is built; an unreadable value is log")
    void theValueInUseIsWrittenAtStart() {
        String[][] values = {{"off", "off"}, {"log", "log"}, {"enforce", "enforce"}, {" ENFORCE ", "enforce"},
                {"Off", "off"}, {null, "log"}, {"", "log"}, {" ", "log"}, {"true", "log"}, {"enforced", "log"},
                {"on", "log"}};
        for (String[] value : values) {
            fx.clearLines();
            fx.guard(value[0]);
            assertEquals(List.of("INFO security.credential-sends.mode=" + value[1]), fx.everyMessage(),
                    "value: " + value[0]);
        }
    }

    @Test
    @DisplayName("an unreadable value writes the line and refuses nobody")
    void anUnreadableValueBehavesAsLog() {
        CustomUserDetails learner = principal("learner-9", "STUDENT");
        for (String value : Arrays.asList(null, "", "on", "enforced")) {
            fx.clearLines();
            assertDoesNotThrow(() -> fx.guard(value).requireStaff(ROUTE, learner, INSTITUTE, PERSON), "value: " + value);
            assertEquals(List.of(refusedLine(ROUTE, "learner-9", PERSON, "not_staff", "log")), fx.written());
        }
    }

    @Test
    @DisplayName("the value is log unless the deployment sets SECURITY_CREDENTIAL_SENDS_MODE")
    void logUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${SECURITY_CREDENTIAL_SENDS_MODE:log}", declared.getProperty("security.credential-sends.mode"));
        Value read = CredentialSendGuard.class.getConstructors()[0].getParameters()[4].getAnnotation(Value.class);
        assertEquals("${security.credential-sends.mode:log}", read.value());

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("log", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("SECURITY_CREDENTIAL_SENDS_MODE", "enforce");
        assertEquals("enforce", deployment.resolveRequiredPlaceholders(read.value()));
    }

    // ---- the caller: staff of the named institute ---------------------------------------------

    /** Every value of the switch: the caller passes and nothing is written. */
    private void assertStaff(CustomUserDetails caller) {
        fx.clearLines();
        for (String mode : MODES) {
            assertDoesNotThrow(() -> fx.guard(mode).requireStaff(ROUTE, caller, INSTITUTE, PERSON), mode);
        }
        assertEquals(List.of(), fx.written());
    }

    /** off: passes, nothing written. log: passes, one line. enforce: 403 and the same line. */
    private void assertNotStaff(CustomUserDetails caller) {
        fx.clearLines();
        assertDoesNotThrow(() -> fx.guard("off").requireStaff(ROUTE, caller, INSTITUTE, PERSON));
        assertEquals(List.of(), fx.written());

        assertDoesNotThrow(() -> fx.guard("log").requireStaff(ROUTE, caller, INSTITUTE, PERSON));
        assertEquals(List.of(refusedLine(ROUTE, caller.getUserId(), PERSON, "not_staff", "log")), fx.written());

        fx.clearLines();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> fx.guard("enforce").requireStaff(ROUTE, caller, INSTITUTE, PERSON));
        assertEquals("Only staff of this institute can do this", refused.getMessage());
        assertEquals(List.of(refusedLine(ROUTE, caller.getUserId(), PERSON, "not_staff", "enforce")), fx.written());
    }

    @Test
    @DisplayName("a teacher, an admin and a custom role of the institute are staff")
    void staffOfTheInstitute() {
        assertStaff(teacher);
        assertStaff(principal("admin-1", "ADMIN"));
        assertStaff(principal("desk-1", "FRONT_DESK"));
        assertStaff(principal("desk-2", "FRONT_DESK", "READ_LEADS", "SEND_CREDENTIALS"));
    }

    @Test
    @DisplayName("a custom role next to STUDENT is staff when auth-service reports the role")
    void aCustomRoleNextToALearnerRole() {
        fx.validator.active(INSTITUTE, "desk-3", "FRONT_DESK", "STUDENT");
        assertStaff(principal("desk-3", "STUDENT", "FRONT_DESK"));
    }

    @Test
    @DisplayName("a learner is not staff")
    void aLearnerIsNotStaff() {
        assertNotStaff(principal("learner-2", "STUDENT"));
        assertNotStaff(principal("parent-2", "PARENT"));
    }

    @Test
    @DisplayName("a learner who holds TEACHER from sign-up next to STUDENT is not staff")
    void aLearnerWithASelfAssignedTeacherRole() {
        fx.validator.active(INSTITUTE, "learner-3", "STUDENT", "TEACHER");
        fx.validator.learnersCreateCourses = true;
        CustomUserDetails caller = principal("learner-3", "STUDENT", "TEACHER");
        assertNotStaff(caller);

        // Where learners cannot give themselves TEACHER, an admin assigned it: staff.
        fx.validator.learnersCreateCourses = false;
        assertStaff(caller);
    }

    @Test
    @DisplayName("staff of another institute are not staff of the named one")
    void staffOfAnotherInstitute() {
        CustomUserDetails caller = principal("teacher-2", "TEACHER");
        // The sign-in carries the roles of the clientId institute only.
        clientId(OTHER_INSTITUTE);
        assertNotStaff(caller);
        clientId(null);
        assertNotStaff(caller);

        clientId(INSTITUTE);
        assertStaff(caller);
    }

    @Test
    @DisplayName("a shop-only account is not staff")
    void aShopOnlyAccountIsNotStaff() {
        assertNotStaff(principal("cashier-1", "COMMERCE_POS_CASHIER"));
    }

    @Test
    @DisplayName("a platform super admin passes as staff, with no clientId and no role")
    void aPlatformSuperAdminPassesAsStaff() {
        clientId(null);
        CustomUserDetails operator = principal("operator-1");
        assertNotStaff(operator);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            assertStaff(operator);
        }
    }

    @Test
    @DisplayName("a request that names no person writes - as its target")
    void aRequestThatNamesNoPerson() {
        fx.guard("log").requireStaff(CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE,
                principal("learner-2", "STUDENT"), INSTITUTE, null);
        assertEquals(List.of(refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE, "learner-2", "-",
                "not_staff", "log")), fx.written());
    }

    @Test
    @DisplayName("only ids are written: any other text becomes the word invalid")
    void onlyIdsAreWritten() {
        fx.guard("log").requireStaff(ROUTE, principal("learner-2", "STUDENT"), INSTITUTE, "someone@example.com\nx=y");
        assertEquals(List.of(refusedLine(ROUTE, "learner-2", "invalid", "not_staff", "log")), fx.written());
    }

    // ---- the person: known in the named institute ----------------------------------------------

    private void assertBelongs(CustomUserDetails caller, String personId) {
        fx.clearLines();
        for (String mode : MODES) {
            assertDoesNotThrow(() -> fx.guard(mode).requirePersonOfInstitute(ROUTE, caller, INSTITUTE, personId), mode);
        }
        assertEquals(List.of(), fx.written());
    }

    private void assertDoesNotBelong(String personId) {
        fx.clearLines();
        clearInvocations(fx.records, fx.authService);
        assertDoesNotThrow(() -> fx.guard("off").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, personId));
        assertEquals(List.of(), fx.written());
        // off looks nothing up.
        verifyNoInteractions(fx.records, fx.authService);

        assertDoesNotThrow(() -> fx.guard("log").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, personId));
        assertEquals(List.of(refusedLine(ROUTE, STAFF, personId, "not_member", "log")), fx.written());

        fx.clearLines();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> fx.guard("enforce").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, personId));
        assertEquals("This person does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(ROUTE, STAFF, personId, "not_member", "enforce")), fx.written());
    }

    @Test
    @DisplayName("a learner or a lead on record in the institute belongs, without asking auth-service")
    void aPersonOnRecordBelongs() {
        // An enrolment row of any status, a form response: one statement on the server's own tables.
        fx.onRecordIn(PERSON, INSTITUTE);
        assertBelongs(teacher, PERSON);
        // A person of two institutes belongs to each.
        fx.onRecordIn("person-2", OTHER_INSTITUTE, INSTITUTE);
        assertBelongs(teacher, "person-2");
        verify(fx.authService, never()).getRoleMembershipsStrict(anyString());
    }

    @Test
    @DisplayName("a guardian, a staff member and a custom role belong by their role in the institute")
    void aPersonWithARoleBelongs() {
        fx.role("guardian-1", INSTITUTE, "PARENT");
        fx.role("admin-1", INSTITUTE, "ADMIN");
        fx.role("desk-1", INSTITUTE, "FRONT_DESK");
        assertBelongs(teacher, "guardian-1");
        assertBelongs(teacher, "admin-1");
        assertBelongs(teacher, "desk-1");
        // One request to auth-service for each check in log and in enforce, none in off.
        verify(fx.authService, times(2)).getRoleMembershipsStrict("guardian-1");
    }

    @Test
    @DisplayName("a person of another institute, or of none, does not belong")
    void aPersonOfAnotherInstituteDoesNotBelong() {
        fx.onRecordIn("learner-b", OTHER_INSTITUTE);
        fx.role("learner-b", OTHER_INSTITUTE, "STUDENT");
        assertDoesNotBelong("learner-b");

        fx.role("admin-b", OTHER_INSTITUTE, "ADMIN");
        assertDoesNotBelong("admin-b");

        assertDoesNotBelong("nobody-1");
    }

    @Test
    @DisplayName("a lead profile in the institute does not make the person belong; a form response does")
    void aLeadProfileAloneIsNotCounted() {
        fx.onlyALeadProfileIn("visitor-1", INSTITUTE);
        assertDoesNotBelong("visitor-1");

        fx.onRecordIn("visitor-1", INSTITUTE);
        assertBelongs(teacher, "visitor-1");
    }

    @Test
    @DisplayName("a platform super admin passes the person rule, and nothing is looked up")
    void aPlatformSuperAdminPassesThePersonRule() {
        fx.onRecordIn("learner-b", OTHER_INSTITUTE);
        CustomUserDetails operator = principal("operator-1");
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            clearInvocations(fx.records, fx.authService);
            assertBelongs(operator, "learner-b");
        }
        verifyNoInteractions(fx.records, fx.authService);
        // The same person, asked for by staff: outside the rule.
        assertDoesNotBelong("learner-b");
    }

    /** off: nothing. log: goes on and writes the failed check. enforce: 503 and the same line. */
    private void assertCouldNotBeChecked(Runnable off, Runnable log, Runnable enforce, String target, String error) {
        fx.clearLines();
        assertDoesNotThrow(off::run);
        assertEquals(List.of(), fx.everyMessage().stream().filter(m -> m.contains("CREDENTIAL_SEND_")).toList());

        assertDoesNotThrow(log::run);
        assertEquals(List.of("WARN " + failedLine(ROUTE, STAFF, target, error, "log")),
                fx.everyMessage().stream().filter(m -> m.contains("CREDENTIAL_SEND_")).toList());

        fx.clearLines();
        VacademyException refused = assertThrows(VacademyException.class, enforce::run);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatus());
        assertEquals("This request could not be checked just now. Please try again.", refused.getMessage());
        assertEquals(List.of(failedLine(ROUTE, STAFF, target, error, "enforce")), fx.written());
    }

    @Test
    @DisplayName("a person who could not be looked up: log goes on, enforce answers 503")
    void aPersonWhoCouldNotBeLookedUp() {
        when(fx.records.ofLearnerOrLead(PERSON)).thenThrow(new IllegalStateException("no connection"));
        assertCouldNotBeChecked(
                () -> fx.guard("off").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, PERSON),
                () -> fx.guard("log").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, PERSON),
                () -> fx.guard("enforce").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, PERSON),
                PERSON, "IllegalStateException");

        // The server's tables do not place the person here and auth-service does not answer.
        when(fx.authService.getRoleMembershipsStrict("person-3")).thenThrow(new IllegalStateException("no answer"));
        assertCouldNotBeChecked(
                () -> fx.guard("off").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, "person-3"),
                () -> fx.guard("log").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, "person-3"),
                () -> fx.guard("enforce").requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, "person-3"),
                "person-3", "VacademyException");
    }

    // ---- the template: the institute's own, or the platform's ----------------------------------

    private void assertOwnTemplates(CustomUserDetails caller, Collection<String> ids) {
        fx.clearLines();
        for (String mode : MODES) {
            assertDoesNotThrow(() -> fx.guard(mode).requireOwnTemplates(ROUTE, caller, INSTITUTE, PERSON, () -> ids), mode);
        }
        assertEquals(List.of(), fx.written());
    }

    private void assertTemplateOfAnotherInstitute(Collection<String> ids) {
        fx.clearLines();
        AtomicInteger asked = new AtomicInteger();
        Supplier<Collection<String>> supplier = () -> {
            asked.incrementAndGet();
            return ids;
        };
        assertDoesNotThrow(() -> fx.guard("off").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, supplier));
        assertEquals(List.of(), fx.written());
        assertEquals(0, asked.get(), "off reads no template");

        assertDoesNotThrow(() -> fx.guard("log").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, supplier));
        assertEquals(List.of(refusedLine(ROUTE, STAFF, PERSON, "other_institute_template", "log")), fx.written());
        assertEquals(1, asked.get());

        fx.clearLines();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> fx.guard("enforce").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, supplier));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(ROUTE, STAFF, PERSON, "other_institute_template", "enforce")), fx.written());
    }

    @Test
    @DisplayName("the institute's own template and a platform template may be used")
    void ownAndPlatformTemplates() {
        fx.templateOf(TEMPLATE, INSTITUTE);
        fx.templateOf("template-platform", "DEFAULT");
        assertOwnTemplates(teacher, List.of(TEMPLATE));
        assertOwnTemplates(teacher, List.of("template-platform"));
        assertOwnTemplates(teacher, List.of(TEMPLATE, "template-platform"));
        // Nothing bound, or an id that names no template: the send finds nothing to send.
        assertOwnTemplates(teacher, Arrays.asList(null, "", " "));
        assertOwnTemplates(teacher, null);
        assertOwnTemplates(teacher, List.of("template-gone"));
    }

    @Test
    @DisplayName("a template of another institute may not be used; two of them write one line")
    void aTemplateOfAnotherInstitute() {
        fx.templateOf(TEMPLATE, INSTITUTE);
        fx.templateOf("template-b", OTHER_INSTITUTE);
        fx.templateOf("template-c", "inst-3");
        assertTemplateOfAnotherInstitute(List.of("template-b"));
        assertTemplateOfAnotherInstitute(List.of(TEMPLATE, "template-b"));
        assertTemplateOfAnotherInstitute(List.of("template-b", "template-c"));
    }

    @Test
    @DisplayName("a platform super admin passes the template rule")
    void aPlatformSuperAdminPassesTheTemplateRule() {
        fx.templateOf("template-b", OTHER_INSTITUTE);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            assertOwnTemplates(principal("operator-1"), List.of("template-b"));
        }
        assertTemplateOfAnotherInstitute(List.of("template-b"));
    }

    @Test
    @DisplayName("a template that could not be looked up: log goes on, enforce answers 503")
    void aTemplateThatCouldNotBeLookedUp() {
        when(fx.records.ofTemplate(TEMPLATE)).thenThrow(new IllegalStateException("no connection"));
        assertCouldNotBeChecked(
                () -> fx.guard("off").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, () -> List.of(TEMPLATE)),
                () -> fx.guard("log").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, () -> List.of(TEMPLATE)),
                () -> fx.guard("enforce").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, () -> List.of(TEMPLATE)),
                PERSON, "IllegalStateException");

        Supplier<Collection<String>> broken = () -> {
            throw new UnsupportedOperationException("binding");
        };
        assertCouldNotBeChecked(
                () -> fx.guard("off").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, broken),
                () -> fx.guard("log").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, broken),
                () -> fx.guard("enforce").requireOwnTemplates(ROUTE, teacher, INSTITUTE, PERSON, broken),
                PERSON, "UnsupportedOperationException");
    }

    // ---- the login: the caller may see it ----------------------------------------------------------

    private UserCredentials loginToSend(String mode, CustomUserDetails caller, String personId) {
        return fx.guard(mode).loginToSend(ROUTE, caller, INSTITUTE, personId);
    }

    /** A person with a stored login and one role in the institute. */
    private void person(String personId, String role) {
        fx.storedLogin(personId, "stored-pw");
        fx.role(personId, INSTITUTE, role);
    }

    /** Every value of the switch: the stored login is handed on, the mails may go, nothing is written. */
    private void assertLoginGiven(CustomUserDetails caller, String personId, String password) {
        fx.clearLines();
        for (String mode : MODES) {
            UserCredentials given = loginToSend(mode, caller, personId);
            assertEquals("name-" + personId, given.getUsername(), mode);
            assertEquals(password, given.getPassword(), mode);
            assertDoesNotThrow(() -> fx.guard(mode).requireVisibleLogin(ROUTE, caller, INSTITUTE, personId), mode);
        }
        assertEquals(List.of(), fx.written());
    }

    /**
     * off: the stored login, nothing written. log: the stored login and one line. enforce: 403,
     * the same line, and the login is not fetched another way. The same before a mail this
     * service does not write itself, for which no login is fetched at all.
     */
    private void assertLoginWithheld(CustomUserDetails caller, String personId) {
        fx.clearLines();
        clearInvocations(fx.authService);
        String user = caller.getUserId() == null ? "-" : caller.getUserId();

        assertEquals("stored-pw", loginToSend("off", caller, personId).getPassword());
        assertDoesNotThrow(() -> fx.guard("off").requireVisibleLogin(ROUTE, caller, INSTITUTE, personId));
        verify(fx.authService, never()).getUsersCredentialsForViewer(anyList(), any());
        verify(fx.authService, never()).getRoleMembershipsStrict(any());
        assertEquals(List.of(), fx.written());

        assertEquals("stored-pw", loginToSend("log", caller, personId).getPassword());
        assertEquals(List.of(refusedLine(ROUTE, user, personId, "login_withheld", "log")), fx.written());
        fx.clearLines();
        assertDoesNotThrow(() -> fx.guard("log").requireVisibleLogin(ROUTE, caller, INSTITUTE, personId));
        assertEquals(List.of(refusedLine(ROUTE, user, personId, "login_withheld", "log")), fx.written());

        clearInvocations(fx.authService);
        for (Runnable asked : List.<Runnable>of(() -> loginToSend("enforce", caller, personId),
                () -> fx.guard("enforce").requireVisibleLogin(ROUTE, caller, INSTITUTE, personId))) {
            fx.clearLines();
            ForbiddenException refused = assertThrows(ForbiddenException.class, asked::run);
            assertEquals("You cannot send this person's login details", refused.getMessage());
            assertEquals(List.of(refusedLine(ROUTE, user, personId, "login_withheld", "enforce")), fx.written());
        }
        verify(fx.authService, never()).getUsersCredentials(anyList());
    }

    @Test
    @DisplayName("a learner's login: enforce uses the entry given for the caller, off and log the one fetched without them")
    void aLoginTheCallerMaySee() {
        person(PERSON, "STUDENT");
        assertLoginGiven(teacher, PERSON, "stored-pw");

        clearInvocations(fx.authService);
        loginToSend("off", teacher, PERSON);
        verify(fx.authService).getUsersCredentials(List.of(PERSON));
        verifyNoMoreInteractions(fx.authService);

        clearInvocations(fx.authService);
        loginToSend("log", teacher, PERSON);
        verify(fx.authService).getUsersCredentialsForViewer(List.of(PERSON), STAFF);
        verify(fx.authService).getUsersCredentials(List.of(PERSON));
        verifyNoMoreInteractions(fx.authService);

        clearInvocations(fx.authService);
        loginToSend("enforce", teacher, PERSON);
        verify(fx.authService).getUsersCredentialsForViewer(List.of(PERSON), STAFF);
        verifyNoMoreInteractions(fx.authService);
    }

    @Test
    @DisplayName("a login auth-service leaves out for the caller is withheld, whatever makes it so")
    void aLoginLeftOutForTheCaller() {
        // Staff of the institute, asked for by a teacher; an admin may see it.
        person("desk-9", "FRONT_DESK");
        assertLoginWithheld(teacher, "desk-9");
        assertLoginGiven(fx.member("admin-1", "ADMIN"), "desk-9", "stored-pw");

        // A role in another institute only; roles that have all ended.
        fx.storedLogin("learner-b", "stored-pw");
        fx.role("learner-b", OTHER_INSTITUTE, "STUDENT");
        assertLoginWithheld(teacher, "learner-b");
        fx.storedLogin("former-1", "stored-pw");
        fx.role("former-1", INSTITUTE, "STUDENT", "DELETED");
        assertLoginWithheld(teacher, "former-1");
    }

    @Test
    @DisplayName("the person named who holds no role in any institute is sent their login; a guardian found through a student is not")
    void aPersonWithoutAnyRole() {
        fx.storedLogin("lead-1", "stored-pw");
        assertLoginGiven(teacher, "lead-1", "stored-pw");

        // enforce asks for the caller first, then for the person's roles, then for the login.
        clearInvocations(fx.authService);
        loginToSend("enforce", teacher, "lead-1");
        verify(fx.authService).getUsersCredentialsForViewer(List.of("lead-1"), STAFF);
        verify(fx.authService).getRoleMembershipsStrict("lead-1");
        verify(fx.authService).getUsersCredentials(List.of("lead-1"));
        verifyNoMoreInteractions(fx.authService);

        // The same person as somebody's guardian: not named by the request, so the roles are not asked for.
        String share = CredentialSendGuard.GUARDIAN_SHARE_CREDENTIALS;
        clearInvocations(fx.authService);
        assertEquals("stored-pw", fx.guard("off")
                .guardianLoginToSend(share, teacher, INSTITUTE, PERSON, "lead-1").getPassword());
        assertEquals("stored-pw", fx.guard("log")
                .guardianLoginToSend(share, teacher, INSTITUTE, PERSON, "lead-1").getPassword());
        assertThrows(ForbiddenException.class, () -> fx.guard("enforce")
                .guardianLoginToSend(share, teacher, INSTITUTE, PERSON, "lead-1"));
        assertEquals(List.of(refusedLine(share, STAFF, PERSON, "lead-1", "login_withheld", "log"),
                refusedLine(share, STAFF, PERSON, "lead-1", "login_withheld", "enforce")), fx.written());
        verify(fx.authService, never()).getRoleMembershipsStrict(anyString());
    }

    @Test
    @DisplayName("a guardian's login the caller may see is handed on; the line names the student and the guardian")
    void aGuardiansLogin() {
        String share = CredentialSendGuard.GUARDIAN_SHARE_CREDENTIALS;
        person("guardian-1", "PARENT");
        for (String mode : MODES) {
            assertEquals("stored-pw", fx.guard(mode)
                    .guardianLoginToSend(share, teacher, INSTITUTE, PERSON, "guardian-1").getPassword(), mode);
        }
        assertEquals(List.of(), fx.written());
    }

    @Test
    @DisplayName("an entry without a stored password is not withheld: handed on as it is, with every value")
    void anEntryWithoutAStoredPassword() {
        fx.role(PERSON, INSTITUTE, "STUDENT");
        for (String password : Arrays.asList(null, "", " ")) {
            fx.storedLogin(PERSON, password);
            assertLoginGiven(teacher, PERSON, password);
        }
    }

    @Test
    @DisplayName("a person auth-service holds no login for: null as with off; enforce refuses one who holds a role")
    void noLoginAtAll() {
        // No role anywhere.
        for (String mode : MODES) {
            assertNull(loginToSend(mode, teacher, "lead-2"), mode);
        }
        assertEquals(List.of(), fx.written());

        fx.role(PERSON, INSTITUTE, "STUDENT");
        assertNull(loginToSend("off", teacher, PERSON));
        assertNull(loginToSend("log", teacher, PERSON));
        assertEquals(List.of(refusedLine(ROUTE, STAFF, PERSON, "login_withheld", "log")), fx.written());
        assertThrows(ForbiddenException.class, () -> loginToSend("enforce", teacher, PERSON));
    }

    @Test
    @DisplayName("a sign-in without a user id is given no login, and none is asked for in its name")
    void aCallerWithoutAnId() {
        person(PERSON, "STUDENT");
        assertLoginWithheld(principal(null, "TEACHER"), PERSON);
        verify(fx.authService, never()).getUsersCredentialsForViewer(anyList(), any());
    }

    @Test
    @DisplayName("a platform super admin: the login is fetched as with off, and nothing is looked up for the rule")
    void aPlatformSuperAdminPassesTheLoginRule() {
        person("desk-9", "FRONT_DESK");
        CustomUserDetails operator = principal("operator-1");
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            clearInvocations(fx.authService);
            assertLoginGiven(operator, "desk-9", "stored-pw");
            verify(fx.authService, times(3)).getUsersCredentials(List.of("desk-9"));
            verifyNoMoreInteractions(fx.authService);
        }
        // The same person without a place on the allowlist.
        assertLoginWithheld(operator, "desk-9");
    }

    @Test
    @DisplayName("a login that could not be checked: log goes on with the login of off, enforce answers 503")
    void aLoginThatCouldNotBeChecked() {
        person(PERSON, "STUDENT");
        when(fx.authService.getUsersCredentialsForViewer(anyList(), anyString()))
                .thenThrow(new VacademyException("Failed", new IllegalStateException("no answer")));
        assertCouldNotBeChecked(
                () -> assertEquals("stored-pw", loginToSend("off", teacher, PERSON).getPassword()),
                () -> assertEquals("stored-pw", loginToSend("log", teacher, PERSON).getPassword()),
                () -> loginToSend("enforce", teacher, PERSON),
                PERSON, "IllegalStateException");
        assertCouldNotBeChecked(
                () -> fx.guard("off").requireVisibleLogin(ROUTE, teacher, INSTITUTE, PERSON),
                () -> fx.guard("log").requireVisibleLogin(ROUTE, teacher, INSTITUTE, PERSON),
                () -> fx.guard("enforce").requireVisibleLogin(ROUTE, teacher, INSTITUTE, PERSON),
                PERSON, "IllegalStateException");
    }

    @Test
    @DisplayName("roles that could not be read do not make the person a lead: log goes on, enforce answers 503")
    void rolesThatCouldNotBeRead() {
        fx.storedLogin("lead-1", "stored-pw");
        when(fx.authService.getRoleMembershipsStrict("lead-1")).thenThrow(new VacademyException("memberships"));
        assertCouldNotBeChecked(
                () -> assertEquals("stored-pw", loginToSend("off", teacher, "lead-1").getPassword()),
                () -> assertEquals("stored-pw", loginToSend("log", teacher, "lead-1").getPassword()),
                () -> loginToSend("enforce", teacher, "lead-1"),
                "lead-1", "VacademyException");
    }

    // ---- the logins of a file -------------------------------------------------------------------

    private static final String EXPORT = CredentialSendGuard.GUARDIAN_EXPORT_CREDENTIALS;

    private List<String> passwords(String mode, List<String> ownerIds) {
        return fx.guard(mode).loginsToExport(EXPORT, teacher, INSTITUTE, ownerIds).stream()
                .map(login -> login.getUserId() + "=" + login.getPassword()).toList();
    }

    private static String withheldLine(String mode, int withheld, int of) {
        return refusedLine(EXPORT, STAFF, "-", "-", "login_withheld", mode) + " withheld=" + withheld + " of=" + of;
    }

    @Test
    @DisplayName("a file of logins the caller may all see: the same with every value, in one call, nothing written")
    void aFileOfLoginsTheCallerMaySee() {
        person("g-1", "PARENT");
        person("g-2", "PARENT");
        fx.storedLogin("g-2", null);
        List<String> owners = List.of("g-1", "g-2");
        for (String mode : MODES) {
            // g-2 has no stored password; that is not a login withheld.
            assertEquals(List.of("g-1=stored-pw", "g-2=null"), passwords(mode, owners), mode);
        }
        assertEquals(List.of(), fx.written());
        verify(fx.authService, times(2)).getUsersCredentials(owners);
        verify(fx.authService, times(2)).getUsersCredentialsForViewer(anyList(), anyString());
    }

    @Test
    @DisplayName("a file with logins the caller may not see: one line with counts of persons, enforce leaves them out")
    void aFileWithLoginsTheCallerMayNotSee() {
        person("g-1", "PARENT");
        fx.storedLogin("g-2", "stored-pw");
        fx.role("g-2", OTHER_INSTITUTE, "PARENT");
        fx.storedLogin("g-3", "stored-pw");
        List<String> everyone = List.of("g-1=stored-pw", "g-2=stored-pw", "g-3=stored-pw");
        // A person named twice is one person; an entry without an id is none.
        List<String> owners = Arrays.asList("g-1", "g-2", null, "g-1", " ", "g-3", "g-2");

        assertEquals(everyone, passwords("off", owners));
        assertEquals(List.of(), fx.written());

        assertEquals(everyone, passwords("log", owners));
        assertEquals(List.of(withheldLine("log", 2, 3)), fx.written());
        // The fetch of off gets the list as it is.
        verify(fx.authService, times(2)).getUsersCredentials(owners);

        fx.clearLines();
        clearInvocations(fx.authService);
        assertEquals(List.of("g-1=stored-pw"), passwords("enforce", owners));
        assertEquals(List.of(withheldLine("enforce", 2, 3)), fx.written());
        verify(fx.authService, never()).getUsersCredentials(anyList());
    }

    @Test
    @DisplayName("a file of nobody asks for nothing; an entry nobody asked for is not added to a file")
    void aFileHoldsOnlyWhomItIsAbout() {
        assertEquals(List.of(), passwords("enforce", Arrays.asList(null, " ")));
        assertEquals(List.of(), passwords("enforce", List.of()));
        verifyNoInteractions(fx.authService);
        assertEquals(List.of(), fx.written());

        when(fx.authService.getUsersCredentialsForViewer(anyList(), anyString())).thenReturn(
                Arrays.asList(login("g-1", "pw-1"), login("someone-else", "their-pw"), null, login(null, "pw")));
        assertEquals(List.of("g-1=pw-1"), passwords("enforce", List.of("g-1", "g-2")));
        assertEquals(List.of(withheldLine("enforce", 1, 2)), fx.written());
    }

    @Test
    @DisplayName("a file that could not be checked: log gives the logins of off, enforce answers 503")
    void aFileThatCouldNotBeChecked() {
        person("g-1", "PARENT");
        when(fx.authService.getUsersCredentialsForViewer(anyList(), anyString()))
                .thenThrow(new IllegalStateException("no answer"));

        assertEquals(List.of("g-1=stored-pw"), passwords("log", List.of("g-1")));
        assertEquals(List.of(failedLine(EXPORT, STAFF, "-", "-", "IllegalStateException", "log")), fx.written());

        fx.clearLines();
        VacademyException answer = assertThrows(VacademyException.class, () -> passwords("enforce", List.of("g-1")));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
        assertEquals(List.of(failedLine(EXPORT, STAFF, "-", "-", "IllegalStateException", "enforce")), fx.written());
    }

    // ---- log: beside the request ------------------------------------------------------------------

    /** Lets the guard's own threads finish, so what they wrote can be read. */
    private static void finish(CredentialSendGuard guard) throws InterruptedException {
        ThreadPoolExecutor threads = (ThreadPoolExecutor) ReflectionTestUtils.getField(guard, "besideTheRequest");
        threads.shutdown();
        assertTrue(threads.awaitTermination(10, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("log: the request does not wait for auth-service; the line is written when it has answered")
    void theRequestDoesNotWaitForTheChecks() throws Exception {
        person("desk-9", "FRONT_DESK");
        CountDownLatch answer = new CountDownLatch(1);
        AtomicReference<String> requestId = new AtomicReference<>();
        when(fx.authService.getUsersCredentialsForViewer(anyList(), anyString())).thenAnswer(inv -> {
            requestId.set(MDC.get(RequestIds.MDC_KEY));
            answer.await();
            return List.of();
        });
        when(fx.records.ofLearnerOrLead("desk-9")).thenAnswer(inv -> {
            answer.await();
            return List.of();
        });
        CredentialSendGuard guard = fx.guardWithItsOwnThreads("log");
        MDC.put(RequestIds.MDC_KEY, "request-1");
        try {
            UserCredentials given = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                MDC.put(RequestIds.MDC_KEY, "request-1");
                guard.requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, "desk-9");
                guard.requireVisibleLogin(ROUTE, teacher, INSTITUTE, "desk-9");
                return guard.loginToSend(ROUTE, teacher, INSTITUTE, "desk-9");
            });
            assertEquals("stored-pw", given.getPassword());
        } finally {
            MDC.remove(RequestIds.MDC_KEY);
            answer.countDown();
        }

        finish(guard);
        assertEquals(List.of(refusedLine(ROUTE, STAFF, "desk-9", "login_withheld", "log"),
                refusedLine(ROUTE, STAFF, "desk-9", "login_withheld", "log")), fx.written());
        // The look-ups carry the id of the request they are about.
        assertEquals("request-1", requestId.get());
    }

    @Test
    @DisplayName("log: with too many checks waiting, the request is answered as with off and the check is written as failed")
    void tooManyChecksWaiting() throws Exception {
        person("desk-9", "FRONT_DESK");
        CredentialSendGuard guard = fx.guardWithItsOwnThreads("log");
        ThreadPoolExecutor threads = (ThreadPoolExecutor) ReflectionTestUtils.getField(guard, "besideTheRequest");
        CountDownLatch free = new CountDownLatch(1);
        try {
            while (threads.getQueue().remainingCapacity() > 0) {
                threads.execute(() -> {
                    try {
                        free.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            clearInvocations(fx.authService);
            assertEquals("stored-pw", guard.loginToSend(ROUTE, teacher, INSTITUTE, "desk-9").getPassword());
            assertEquals(List.of(failedLine(ROUTE, STAFF, "desk-9", "RejectedExecutionException", "log")),
                    fx.written());
            verify(fx.authService).getUsersCredentials(List.of("desk-9"));
            verifyNoMoreInteractions(fx.authService);
        } finally {
            free.countDown();
            finish(guard);
        }
    }

    @Test
    @DisplayName("enforce: the request waits for its checks, on its own thread")
    void enforceChecksInTheRequest() {
        person("desk-9", "FRONT_DESK");
        AtomicReference<Thread> asked = new AtomicReference<>();
        when(fx.records.ofLearnerOrLead("desk-9")).thenAnswer(inv -> {
            asked.set(Thread.currentThread());
            return List.of();
        });
        CredentialSendGuard guard = fx.guardWithItsOwnThreads("enforce");
        guard.requirePersonOfInstitute(ROUTE, teacher, INSTITUTE, "desk-9");
        assertSame(Thread.currentThread(), asked.get());
        assertThrows(ForbiddenException.class, () -> guard.loginToSend(ROUTE, teacher, INSTITUTE, "desk-9"));
    }
}
