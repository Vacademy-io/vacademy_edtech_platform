package vacademy.io.admin_core_service.features.learner_credentials;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.learner_credentials.controller.LearnerCredentialController;
import vacademy.io.admin_core_service.features.learner_credentials.dto.LearnerCredentialSendResult;
import vacademy.io.admin_core_service.features.learner_credentials.enums.CredentialDeliveryMode;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.admin_core_service.features.learner_credentials.service.LearnerCredentialShareService;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification.service.NotificationTemplateBindingService;
import vacademy.io.admin_core_service.features.parent_link.dto.CredentialTemplateConfigDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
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
 * POST /admin-core-service/learner-credentials/v1/send and the template routes next to it, from
 * the controller down to what is asked of auth-service and handed to the sender, with the three
 * values of security.credential-sends.mode. The real guard, validator and role-row test run.
 */
class LearnerCredentialSendRouteTest {

    private static final String ROUTE = CredentialSendGuard.LEARNER_CREDENTIALS_SEND;
    private static final NotificationTemplateType EMAIL = NotificationTemplateType.EMAIL;
    private static final NotificationTemplateType WHATSAPP = NotificationTemplateType.WHATSAPP;
    private static final CredentialDeliveryMode OWN_WORDS = CredentialDeliveryMode.TEMPLATE;
    private static final CredentialDeliveryMode BUILT_IN = CredentialDeliveryMode.DEFAULT;
    private static final NotificationEventType EVENT = NotificationEventType.LEARNER_CREDENTIALS_SHARED;
    private static final String NOT_OF_THE_INSTITUTE = "This person does not belong to this institute";
    private static final String NOT_TO_BE_SEEN = "You cannot send this person's login details";
    private static final String STAFF = "staff-1";
    private static final String LEARNER = "learner-1";
    private static final String STRANGER = "learner-b";
    private static final String OWN_TEMPLATE = "template-own";
    private static final String OTHER_TEMPLATE = "template-b";
    private static final String PLATFORM_TEMPLATE = "template-platform";

    private CredentialSendFixture fx;
    private DynamicNotificationService sender;
    private NotificationTemplateBindingService bindings;
    /** The template bound for the institute, by channel; one named for a send is used in its place. */
    private final Map<NotificationTemplateType, String> bound =
            new HashMap<>(Map.of(EMAIL, OWN_TEMPLATE, WHATSAPP, OWN_TEMPLATE));
    private CustomUserDetails teacher;
    private UserDTO learner;
    private UserDTO stranger;

    @BeforeEach
    void setUp() {
        fx = new CredentialSendFixture();
        sender = mock(DynamicNotificationService.class);
        bindings = mock(NotificationTemplateBindingService.class);
        when(sender.templateIdForSend(eq(EVENT), eq(INSTITUTE), any(), any())).thenAnswer(inv -> {
            String named = inv.getArgument(3);
            return named != null ? named : bound.get(inv.<NotificationTemplateType>getArgument(2));
        });
        when(sender.sendLearnerCredentialsNotification(anyString(), any(), any(), any(), any(), any()))
                .thenReturn(true);
        fx.templateOf(OWN_TEMPLATE, INSTITUTE);
        fx.templateOf(OTHER_TEMPLATE, OTHER_INSTITUTE);
        fx.templateOf(PLATFORM_TEMPLATE, "DEFAULT");

        teacher = fx.member(STAFF, "TEACHER");
        // A learner of the institute.
        learner = person(LEARNER, "stored-pw");
        fx.onRecordIn(LEARNER, INSTITUTE);
        fx.role(LEARNER, INSTITUTE, "STUDENT");
        // A learner of another institute, with nothing in this one.
        stranger = person(STRANGER, "their-pw");
        fx.onRecordIn(STRANGER, OTHER_INSTITUTE);
        fx.role(STRANGER, OTHER_INSTITUTE, "STUDENT");
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    /** A person with an account and a stored login; where they belong is up to the test. */
    private UserDTO person(String userId, String password) {
        fx.storedLogin(userId, password);
        return fx.person(userId);
    }

    private LearnerCredentialController controller(String mode) {
        CredentialSendGuard guard = fx.guard(mode);
        return new LearnerCredentialController(
                new LearnerCredentialShareService(fx.authService, sender, bindings, guard), guard);
    }

    private LearnerCredentialSendResult send(String mode, CustomUserDetails caller, String userId,
                                             CredentialDeliveryMode delivery, String templateId) {
        return controller(mode).send(caller, INSTITUTE, userId, List.of(EMAIL), delivery, templateId).getBody();
    }

    /** Forgets what was called and written so far; what auth-service and the sender answer stays. */
    private void startAgain() {
        clearInvocations(fx.authService, fx.records, sender, bindings);
        fx.clearLines();
    }

    private void verifySent(UserDTO to, String password, String templateId) {
        verify(sender).sendLearnerCredentialsNotification(INSTITUTE, EMAIL, to, "name-" + to.getId(), password,
                templateId);
    }

    /** The mail of this kind went to the person: the template with their login, or auth-service's own mail. */
    private void verifySent(CredentialDeliveryMode delivery, UserDTO to, String password) {
        if (delivery == BUILT_IN) {
            verify(fx.authService).sendCredToUsers(List.of(to.getId()));
        } else {
            verifySent(to, password, null);
        }
    }

    private void verifyNothingSent() {
        verify(sender, never()).sendLearnerCredentialsNotification(any(), any(), any(), any(), any(), any());
        verify(sender, never()).sendLearnerCredentialsNotification(any(), any(), any(), any(), any());
        verify(fx.authService, never()).sendCredToUsers(anyList());
    }

    /** Both kinds of mail go to the person with every value of the switch, and no line is written. */
    private void assertSent(CustomUserDetails caller, UserDTO to, String password) {
        for (CredentialDeliveryMode delivery : List.of(OWN_WORDS, BUILT_IN)) {
            for (String mode : MODES) {
                startAgain();
                assertEquals(List.of("EMAIL"), send(mode, caller, to.getId(), delivery, null).getSentChannels(), mode);
                verifySent(delivery, to, password);
                assertEquals(List.of(), fx.written(), delivery + " " + mode);
            }
        }
    }

    /**
     * Both kinds of mail: off sends and writes nothing; log sends the same and writes one line for
     * each of {@code reasons}; enforce answers 403 with {@code sentence}, sends nothing and writes
     * the first of them.
     */
    private void assertRefused(CustomUserDetails caller, UserDTO to, String password, String sentence,
                               String... reasons) {
        String user = caller.getUserId();
        for (CredentialDeliveryMode delivery : List.of(OWN_WORDS, BUILT_IN)) {
            startAgain();
            assertEquals(List.of("EMAIL"), send("off", caller, to.getId(), delivery, null).getSentChannels());
            verifySent(delivery, to, password);
            assertEquals(List.of(), fx.written(), delivery + " off");

            startAgain();
            assertEquals(List.of("EMAIL"), send("log", caller, to.getId(), delivery, null).getSentChannels());
            verifySent(delivery, to, password);
            assertEquals(Arrays.stream(reasons).map(r -> refusedLine(ROUTE, user, to.getId(), r, "log")).toList(),
                    fx.written());

            startAgain();
            ForbiddenException refused = assertThrows(ForbiddenException.class,
                    () -> send("enforce", caller, to.getId(), delivery, null));
            assertEquals(sentence, refused.getMessage());
            assertEquals(List.of(refusedLine(ROUTE, user, to.getId(), reasons[0], "enforce")), fx.written());
            verifyNothingSent();
            verify(fx.authService, never()).getUsersCredentials(anyList());
        }
    }

    // ---- a rightful request -------------------------------------------------------------------

    @Test
    @DisplayName("staff send a learner of the institute their login, with every value of the switch")
    void staffSendALearnerOfTheInstituteTheirLogin() {
        for (String mode : MODES) {
            LearnerCredentialSendResult answer = send(mode, teacher, LEARNER, null, null);
            assertEquals(List.of("EMAIL"), answer.getSentChannels(), mode);
            assertEquals(List.of(), answer.getSkippedChannels(), mode);
            assertEquals("Credentials sent on EMAIL.", answer.getMessage(), mode);
        }
        verify(sender, times(3)).sendLearnerCredentialsNotification(INSTITUTE, EMAIL, learner, "name-" + LEARNER,
                "stored-pw", null);
        // off and log send the login fetched without naming anyone; log and enforce ask for the staff member.
        verify(fx.authService, times(2)).getUsersCredentials(List.of(LEARNER));
        verify(fx.authService, times(2)).getUsersCredentialsForViewer(List.of(LEARNER), STAFF);
        // The learner is on record here, and the login is given: nobody's roles are asked.
        verify(fx.authService, never()).getRoleMembershipsStrict(anyString());
        assertEquals(List.of(), fx.written());
    }

    @Test
    @DisplayName("people the institute knows by a role only: a guardian for a teacher, colleagues for an admin")
    void peopleKnownByTheirRole() {
        UserDTO guardian = person("guardian-1", "guardian-pw");
        fx.role("guardian-1", INSTITUTE, "PARENT");
        assertSent(teacher, guardian, "guardian-pw");

        CustomUserDetails admin = fx.member("admin-1", "ADMIN");
        for (String role : List.of("ADMIN", "TEACHER", "FRONT_DESK")) {
            UserDTO colleague = person("colleague-" + role, "pw-" + role);
            fx.role(colleague.getId(), INSTITUTE, role);
            assertSent(admin, colleague, "pw-" + role);
        }
    }

    @Test
    @DisplayName("the built-in mail goes to a learner of the institute with every value of the switch")
    void theBuiltInMailForALearnerOfTheInstitute() {
        for (String mode : MODES) {
            LearnerCredentialSendResult answer = send(mode, teacher, LEARNER, BUILT_IN, null);
            assertEquals(List.of("EMAIL"), answer.getSentChannels(), mode);
            assertEquals("Credentials sent using the system default email.", answer.getMessage(), mode);
        }
        verify(fx.authService, times(3)).sendCredToUsers(List.of(LEARNER));
        // auth-service writes that mail itself: log and enforce only ask whether the caller may see the login.
        verify(fx.authService, times(2)).getUsersCredentialsForViewer(List.of(LEARNER), STAFF);
        verify(fx.authService, never()).getUsersCredentials(anyList());
        assertEquals(List.of(), fx.written());
    }

    // ---- the person ---------------------------------------------------------------------------

    @Test
    @DisplayName("a person of another institute: enforce reads no login and sends nothing; log and off send it")
    void aPersonOfAnotherInstitute() {
        // off: the message goes out; nothing is looked up and nothing is written.
        assertEquals(List.of("EMAIL"), send("off", teacher, STRANGER, null, null).getSentChannels());
        verifySent(stranger, "their-pw", null);
        verifyNoInteractions(fx.records);
        verify(fx.authService, never()).getRoleMembershipsStrict(anyString());
        verify(fx.authService, never()).getUsersCredentialsForViewer(anyList(), anyString());
        assertEquals(List.of(), fx.written());

        // enforce: 403. auth-service is asked which institutes the person has a role in, and
        // for nothing else: not for the person's record, not for the login.
        startAgain();
        assertThrows(ForbiddenException.class, () -> send("enforce", teacher, STRANGER, null, null));
        verify(fx.authService).getRoleMembershipsStrict(STRANGER);
        verifyNoMoreInteractions(fx.authService);
        verifyNoInteractions(sender);

        // Both rules look at the person: not of this institute, and of one where the caller is no staff.
        assertRefused(teacher, stranger, "their-pw", NOT_OF_THE_INSTITUTE, "not_member", "login_withheld");
    }

    @Test
    @DisplayName("a person the institute knows by a lead profile only is not of the institute")
    void aPersonKnownByALeadProfileOnly() {
        UserDTO visitor = person("visitor-1", "visitor-pw");
        fx.onlyALeadProfileIn("visitor-1", INSTITUTE);
        assertRefused(teacher, visitor, "visitor-pw", NOT_OF_THE_INSTITUTE, "not_member");
    }

    @Test
    @DisplayName("a lead of the institute who holds no role anywhere is sent their login")
    void aLeadWithoutAnyRole() {
        UserDTO lead = person("lead-1", "lead-pw");
        fx.onRecordIn("lead-1", INSTITUTE);
        assertSent(teacher, lead, "lead-pw");

        // enforce: asked for the caller, then for the lead's roles, then as without a caller.
        startAgain();
        send("enforce", teacher, "lead-1", null, null);
        verify(fx.authService).getUsersCredentialsForViewer(List.of("lead-1"), STAFF);
        verify(fx.authService).getRoleMembershipsStrict("lead-1");
        verify(fx.authService).getUsersCredentials(List.of("lead-1"));
    }

    // ---- the login ----------------------------------------------------------------------------

    @Test
    @DisplayName("a staff member's login is not a teacher's to send, whatever the staff member's role")
    void aTeacherDoesNotSendAStaffMembersLogin() {
        for (String role : List.of("ADMIN", "TEACHER", "FRONT_DESK")) {
            UserDTO colleague = person("colleague-" + role, "pw-" + role);
            fx.role(colleague.getId(), INSTITUTE, role);
            assertRefused(teacher, colleague, "pw-" + role, NOT_TO_BE_SEEN, "login_withheld");
        }
        // A learner of the institute who also works somewhere is staff there.
        fx.role(LEARNER, OTHER_INSTITUTE, "TEACHER");
        assertRefused(teacher, learner, "stored-pw", NOT_TO_BE_SEEN, "login_withheld");
    }

    @Test
    @DisplayName("a lead whose first role is in another institute, and a person whose roles have all ended")
    void aRowOfTheInstituteIsNotEnoughForALogin() {
        UserDTO lead = person("lead-2", "lead-pw");
        fx.onRecordIn("lead-2", INSTITUTE);
        assertSent(teacher, lead, "lead-pw");
        fx.role("lead-2", OTHER_INSTITUTE, "STUDENT");
        assertRefused(teacher, lead, "lead-pw", NOT_TO_BE_SEEN, "login_withheld");

        UserDTO former = person("former-1", "former-pw");
        fx.onRecordIn("former-1", INSTITUTE);
        fx.role("former-1", INSTITUTE, "STUDENT", "DELETED");
        assertRefused(teacher, former, "former-pw", NOT_TO_BE_SEEN, "login_withheld");
    }

    @Test
    @DisplayName("a person with no stored password: the same message, without a password, with every value")
    void aPersonWithoutAStoredPassword() {
        fx.storedLogin(LEARNER, null);
        assertSent(teacher, learner, null);

        // enforce has its answer from the fetch for the caller; the login is not fetched again.
        startAgain();
        send("enforce", teacher, LEARNER, null, null);
        verify(fx.authService, never()).getUsersCredentials(anyList());
    }

    @Test
    @DisplayName("a person auth-service holds no login for: every value answers that none was found")
    void aPersonWithNoLogin() {
        fx.person("lead-3");
        fx.onRecordIn("lead-3", INSTITUTE);
        for (String mode : MODES) {
            VacademyException answer = assertThrows(VacademyException.class,
                    () -> send(mode, teacher, "lead-3", null, null), mode);
            assertEquals("Credentials not found for user: lead-3", answer.getMessage(), mode);
            assertEquals(HttpStatus.NOT_EXTENDED, answer.getStatus(), mode);
        }
        assertEquals(List.of(), fx.written());
        verifyNothingSent();
    }

    @Test
    @DisplayName("auth-service does not answer for the caller: log sends as off and writes it, enforce answers 503")
    void theLoginCannotBeChecked() {
        doThrow(new IllegalStateException("no answer")).when(fx.authService)
                .getUsersCredentialsForViewer(anyList(), anyString());
        for (CredentialDeliveryMode delivery : List.of(OWN_WORDS, BUILT_IN)) {
            startAgain();
            assertEquals(List.of("EMAIL"), send("off", teacher, LEARNER, delivery, null).getSentChannels());
            verifySent(delivery, learner, "stored-pw");
            assertEquals(List.of(), fx.written());

            startAgain();
            assertEquals(List.of("EMAIL"), send("log", teacher, LEARNER, delivery, null).getSentChannels());
            verifySent(delivery, learner, "stored-pw");
            assertEquals(List.of(failedLine(ROUTE, STAFF, LEARNER, "IllegalStateException", "log")), fx.written());

            startAgain();
            VacademyException answer = assertThrows(VacademyException.class,
                    () -> send("enforce", teacher, LEARNER, delivery, null));
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
            assertEquals(List.of(failedLine(ROUTE, STAFF, LEARNER, "IllegalStateException", "enforce")), fx.written());
            verifyNothingSent();
            verify(fx.authService, never()).getUsersCredentials(anyList());
        }
    }

    // ---- the caller ---------------------------------------------------------------------------

    @Test
    @DisplayName("a platform super admin sends for any person, with every value")
    void aPlatformSuperAdminSendsForAnyPerson() {
        CustomUserDetails operator = principal("operator-1");
        clientId(null);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            for (String mode : MODES) {
                assertEquals(List.of("EMAIL"), send(mode, operator, STRANGER, null, OTHER_TEMPLATE).getSentChannels(),
                        mode);
            }
        }
        verify(sender, times(3)).sendLearnerCredentialsNotification(INSTITUTE, EMAIL, stranger, "name-" + STRANGER,
                "their-pw", OTHER_TEMPLATE);
        assertEquals(List.of(), fx.written());
    }

    /**
     * A caller who is not staff of the institute: off and log send, enforce answers 403 before
     * anything is looked up. {@code more}: what the later rules write besides, with log.
     */
    private void assertSendIsForStaff(CustomUserDetails caller, String... more) {
        startAgain();
        assertEquals(List.of("EMAIL"), send("off", caller, LEARNER, null, null).getSentChannels());
        verifySent(learner, "stored-pw", null);
        assertEquals(List.of(), fx.written());

        startAgain();
        assertEquals(List.of("EMAIL"), send("log", caller, LEARNER, null, null).getSentChannels());
        verifySent(learner, "stored-pw", null);
        assertEquals("not_staff", reasonsWritten().get(0));
        assertEquals(List.of(more), reasonsWritten().subList(1, fx.written().size()));

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> send("enforce", caller, LEARNER, null, null));
        assertEquals("Only staff of this institute can do this", refused.getMessage());
        assertEquals(List.of(refusedLine(ROUTE, caller.getUserId(), LEARNER, "not_staff", "enforce")), fx.written());
        verifyNoInteractions(fx.authService, fx.records, sender);
    }

    private List<String> reasonsWritten() {
        return fx.written().stream().map(line -> line.replaceAll(".* reason=(\\S+) .*", "$1")).toList();
    }

    @Test
    @DisplayName("a learner, and a learner who holds TEACHER from sign-up, do not send logins")
    void aLearnerWithASelfAssignedTeacherRoleIsNotStaff() {
        assertSendIsForStaff(fx.member("learner-2", "STUDENT"), "login_withheld");

        fx.validator.active(INSTITUTE, "learner-3", "STUDENT", "TEACHER");
        assertSendIsForStaff(fx.member("learner-3", "STUDENT", "TEACHER"), "login_withheld");
    }

    @Test
    @DisplayName("staff signed in to another institute do not send logins in this one")
    void staffOfAnotherInstitute() {
        // The sign-in carries the roles of the clientId institute, which is not the one named. The
        // second also works in the institute named, so only the staff rule stops them.
        clientId(OTHER_INSTITUTE);
        fx.role("teacher-2", OTHER_INSTITUTE, "TEACHER");
        assertSendIsForStaff(principal("teacher-2", "TEACHER"), "login_withheld");
        assertSendIsForStaff(fx.member("teacher-3", "TEACHER"));
    }

    @Test
    @DisplayName("an admin and a custom role send as staff")
    void anAdminAndACustomRoleAreStaff() {
        assertSent(fx.member("admin-1", "ADMIN"), learner, "stored-pw");
        assertSent(fx.member("desk-1", "FRONT_DESK"), learner, "stored-pw");
        // Also an admin who is enrolled as a learner.
        assertSent(fx.member("admin-3", "ADMIN", "STUDENT"), learner, "stored-pw");
    }

    @Test
    @DisplayName("a custom role next to a learner role is staff here; the login is sent only if auth-service gives it")
    void aCustomRoleNextToALearnerRole() {
        CustomUserDetails desk = fx.member("desk-3", "STUDENT", "FRONT_DESK");
        fx.validator.active(INSTITUTE, "desk-3", "STUDENT", "FRONT_DESK");
        // auth-service leaves the login out for them; the staff rule is not what refuses.
        assertRefused(desk, learner, "stored-pw", NOT_TO_BE_SEEN, "login_withheld");

        // The same caller, when auth-service gives them the login.
        when(fx.authService.getUsersCredentialsForViewer(List.of(LEARNER), "desk-3"))
                .thenReturn(List.of(CredentialSendFixture.login(LEARNER, "stored-pw")));
        assertSent(desk, learner, "stored-pw");
    }

    // ---- the template -------------------------------------------------------------------------

    /** off and log send with the template; enforce answers 403 and reads neither the person nor the login. */
    private void assertTemplateOfAnotherInstitute(String namedForThisSend) {
        startAgain();
        assertEquals(List.of("EMAIL"), send("off", teacher, LEARNER, null, namedForThisSend).getSentChannels());
        verifySent(learner, "stored-pw", namedForThisSend);
        verify(fx.records, never()).ofTemplate(anyString());
        verify(sender, never()).templateIdForSend(any(), any(), any(), any());
        assertEquals(List.of(), fx.written());

        startAgain();
        assertEquals(List.of("EMAIL"), send("log", teacher, LEARNER, null, namedForThisSend).getSentChannels());
        verifySent(learner, "stored-pw", namedForThisSend);
        assertEquals(List.of(refusedLine(ROUTE, STAFF, LEARNER, "other_institute_template", "log")), fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> send("enforce", teacher, LEARNER, null, namedForThisSend));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(ROUTE, STAFF, LEARNER, "other_institute_template", "enforce")),
                fx.written());
        verifyNothingSent();
        verifyNoInteractions(fx.authService);
    }

    @Test
    @DisplayName("a template of another institute named for one send")
    void aTemplateOfAnotherInstituteNamedForOneSend() {
        assertTemplateOfAnotherInstitute(OTHER_TEMPLATE);
    }

    @Test
    @DisplayName("a template of another institute bound for the institute")
    void aBoundTemplateOfAnotherInstitute() {
        bound.put(EMAIL, OTHER_TEMPLATE);
        assertTemplateOfAnotherInstitute(null);
    }

    @Test
    @DisplayName("two channels, and only the template of the second is another institute's: enforce sends on neither")
    void onlyTheSecondChannelsTemplateIsOfAnotherInstitute() {
        List<NotificationTemplateType> both = List.of(EMAIL, WHATSAPP);
        for (String mode : MODES) {
            assertEquals(List.of("EMAIL", "WHATSAPP"), controller(mode)
                    .send(teacher, INSTITUTE, LEARNER, both, null, null).getBody().getSentChannels(), mode);
        }
        assertEquals(List.of(), fx.written());

        bound.put(WHATSAPP, OTHER_TEMPLATE);
        for (String mode : List.of("off", "log")) {
            startAgain();
            assertEquals(List.of("EMAIL", "WHATSAPP"), controller(mode)
                    .send(teacher, INSTITUTE, LEARNER, both, null, null).getBody().getSentChannels(), mode);
            verify(sender).sendLearnerCredentialsNotification(INSTITUTE, EMAIL, learner, "name-" + LEARNER,
                    "stored-pw", null);
            verify(sender).sendLearnerCredentialsNotification(INSTITUTE, WHATSAPP, learner, "name-" + LEARNER,
                    "stored-pw", null);
        }
        assertEquals(List.of(refusedLine(ROUTE, STAFF, LEARNER, "other_institute_template", "log")), fx.written());

        startAgain();
        assertThrows(ForbiddenException.class,
                () -> controller("enforce").send(teacher, INSTITUTE, LEARNER, both, null, null));
        assertEquals(List.of(refusedLine(ROUTE, STAFF, LEARNER, "other_institute_template", "enforce")),
                fx.written());
        verifyNothingSent();
    }

    @Test
    @DisplayName("the institute's own template, a platform template, and an id that names none are used")
    void ownAndPlatformTemplatesAreUsed() {
        for (String named : Arrays.asList(null, OWN_TEMPLATE, PLATFORM_TEMPLATE, "template-gone")) {
            for (String mode : MODES) {
                assertEquals(List.of("EMAIL"), send(mode, teacher, LEARNER, null, named).getSentChannels(),
                        named + " " + mode);
            }
            verify(sender, times(3)).sendLearnerCredentialsNotification(INSTITUTE, EMAIL, learner,
                    "name-" + LEARNER, "stored-pw", named);
        }
        assertEquals(List.of(), fx.written());
    }

    // ---- the template routes ------------------------------------------------------------------

    @Test
    @DisplayName("reading and choosing the template is for staff: enforce answers a learner 403 and the binding stays")
    void theTemplateRoutesAreForStaff() {
        CustomUserDetails learnerCaller = fx.member("learner-2", "STUDENT");
        CredentialTemplateConfigDTO inUse = CredentialTemplateConfigDTO.builder().templateId(OWN_TEMPLATE).build();
        when(bindings.get(EVENT, INSTITUTE, EMAIL)).thenReturn(inUse);

        // off: every request is answered, nothing written.
        LearnerCredentialController off = controller("off");
        assertSame(inUse, off.getTemplateConfig(learnerCaller, INSTITUTE, EMAIL).getBody());
        off.setTemplateConfig(learnerCaller, INSTITUTE, EMAIL, OWN_TEMPLATE, null);
        off.clearTemplateConfig(learnerCaller, INSTITUTE, EMAIL);
        verify(bindings).set(EVENT, INSTITUTE, EMAIL, OWN_TEMPLATE);
        verify(bindings).clear(EVENT, INSTITUTE, EMAIL);
        assertEquals(List.of(), fx.written());

        // log: the same answers, one line for each request.
        startAgain();
        LearnerCredentialController log = controller("log");
        assertSame(inUse, log.getTemplateConfig(learnerCaller, INSTITUTE, EMAIL).getBody());
        log.setTemplateConfig(learnerCaller, INSTITUTE, EMAIL, OWN_TEMPLATE, null);
        log.clearTemplateConfig(learnerCaller, INSTITUTE, EMAIL);
        verify(bindings).set(EVENT, INSTITUTE, EMAIL, OWN_TEMPLATE);
        verify(bindings).clear(EVENT, INSTITUTE, EMAIL);
        assertEquals(List.of(
                refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_GET_TEMPLATE, "learner-2", "-", "not_staff", "log"),
                refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE, "learner-2", "-", "not_staff", "log"),
                refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_CLEAR_TEMPLATE, "learner-2", "-", "not_staff", "log")),
                fx.written());

        // enforce: 403 each, and the binding is neither read nor changed.
        startAgain();
        LearnerCredentialController enforce = controller("enforce");
        assertThrows(ForbiddenException.class, () -> enforce.getTemplateConfig(learnerCaller, INSTITUTE, EMAIL));
        assertThrows(ForbiddenException.class,
                () -> enforce.setTemplateConfig(learnerCaller, INSTITUTE, EMAIL, OWN_TEMPLATE, null));
        assertThrows(ForbiddenException.class, () -> enforce.clearTemplateConfig(learnerCaller, INSTITUTE, EMAIL));
        verifyNoInteractions(bindings);
        assertEquals(List.of(
                refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_GET_TEMPLATE, "learner-2", "-", "not_staff", "enforce"),
                refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE, "learner-2", "-", "not_staff", "enforce"),
                refusedLine(CredentialSendGuard.LEARNER_CREDENTIALS_CLEAR_TEMPLATE, "learner-2", "-", "not_staff", "enforce")),
                fx.written());

        // Staff of the institute, with every value.
        startAgain();
        for (String mode : MODES) {
            LearnerCredentialController forStaff = controller(mode);
            assertSame(inUse, forStaff.getTemplateConfig(teacher, INSTITUTE, EMAIL).getBody(), mode);
            forStaff.setTemplateConfig(teacher, INSTITUTE, EMAIL, OWN_TEMPLATE, null);
            forStaff.clearTemplateConfig(teacher, INSTITUTE, EMAIL);
        }
        verify(bindings, times(3)).set(EVENT, INSTITUTE, EMAIL, OWN_TEMPLATE);
        verify(bindings, times(3)).clear(EVENT, INSTITUTE, EMAIL);
        assertEquals(List.of(), fx.written());
    }

    @Test
    @DisplayName("choosing a template of another institute: off and log store it, enforce answers 403 and stores nothing")
    void choosingATemplateOfAnotherInstitute() {
        String route = CredentialSendGuard.LEARNER_CREDENTIALS_SET_TEMPLATE;
        controller("off").setTemplateConfig(teacher, INSTITUTE, EMAIL, OTHER_TEMPLATE, null);
        verify(bindings).set(EVENT, INSTITUTE, EMAIL, OTHER_TEMPLATE);
        assertEquals(List.of(), fx.written());

        startAgain();
        controller("log").setTemplateConfig(teacher, INSTITUTE, EMAIL, OTHER_TEMPLATE, null);
        verify(bindings).set(EVENT, INSTITUTE, EMAIL, OTHER_TEMPLATE);
        assertEquals(List.of(refusedLine(route, STAFF, "-", "other_institute_template", "log")), fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> controller("enforce").setTemplateConfig(teacher, INSTITUTE, EMAIL, OTHER_TEMPLATE, null));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(route, STAFF, "-", "other_institute_template", "enforce")), fx.written());
        verifyNoInteractions(bindings);

        // The institute's own, a platform template, and an id that names none (refused by the store itself).
        for (String template : List.of(OWN_TEMPLATE, PLATFORM_TEMPLATE, "template-gone")) {
            startAgain();
            for (String mode : MODES) {
                controller(mode).setTemplateConfig(teacher, INSTITUTE, WHATSAPP, template, null);
            }
            verify(bindings, times(3)).set(EVENT, INSTITUTE, WHATSAPP, template);
            assertEquals(List.of(), fx.written());
        }
    }
}
