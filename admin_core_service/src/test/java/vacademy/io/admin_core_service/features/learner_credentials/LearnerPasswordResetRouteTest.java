package vacademy.io.admin_core_service.features.learner_credentials;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.learner.service.LearnerPortalAccessService;
import vacademy.io.admin_core_service.features.learner_credentials.controller.LearnerPasswordResetController;
import vacademy.io.admin_core_service.features.learner_credentials.dto.LearnerCredentialSendResult;
import vacademy.io.admin_core_service.features.learner_credentials.dto.PasswordResetLinkDTO;
import vacademy.io.admin_core_service.features.learner_credentials.enums.CredentialDeliveryMode;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.admin_core_service.features.learner_credentials.service.LearnerPasswordResetService;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification.service.NotificationTemplateBindingService;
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
 * POST /admin-core-service/learner-password-reset/v1/send, GET .../v1/link and the choice of the
 * template next to them, from the controller down to what is asked of auth-service and handed to
 * the sender, with the three values of security.credential-sends.mode. The real guard, validator
 * and role-row test run.
 */
class LearnerPasswordResetRouteTest {

    private static final String SEND = CredentialSendGuard.PASSWORD_RESET_SEND;
    private static final String LINK = CredentialSendGuard.PASSWORD_RESET_LINK;
    private static final NotificationTemplateType EMAIL = NotificationTemplateType.EMAIL;
    private static final NotificationTemplateType WHATSAPP = NotificationTemplateType.WHATSAPP;
    private static final CredentialDeliveryMode OWN_WORDS = CredentialDeliveryMode.TEMPLATE;
    private static final NotificationEventType EVENT = NotificationEventType.LEARNER_PASSWORD_RESET;
    private static final String NOT_OF_THE_INSTITUTE = "This person does not belong to this institute";
    private static final String NOT_TO_BE_SEEN = "You cannot send this person's login details";
    private static final String STAFF = "staff-1";
    private static final String LEARNER = "learner-1";
    private static final String STRANGER = "learner-b";
    private static final String OWN_TEMPLATE = "template-own";
    private static final String OTHER_TEMPLATE = "template-b";
    private static final String PLATFORM_TEMPLATE = "template-platform";
    private static final String LINK_TEMPLATE = "https://portal.example.com/reset?username={username}";

    /** The three requests about one person, and the route each is written under. */
    private enum Request {
        BUILT_IN_MAIL(SEND), OWN_MAIL(SEND), THE_LINK(LINK);

        private final String route;

        Request(String route) {
            this.route = route;
        }
    }

    private CredentialSendFixture fx;
    private DynamicNotificationService sender;
    private NotificationTemplateBindingService bindings;
    private LearnerPortalAccessService portal;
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
        portal = mock(LearnerPortalAccessService.class);
        when(sender.templateIdForSend(eq(EVENT), eq(INSTITUTE), any(), any())).thenAnswer(inv -> {
            String named = inv.getArgument(3);
            return named != null ? named : bound.get(inv.<NotificationTemplateType>getArgument(2));
        });
        when(sender.sendLearnerPasswordResetNotification(anyString(), any(), any(), any(), any(), any(), any()))
                .thenReturn(true);
        when(portal.sendCredForLMS(eq(INSTITUTE), any(), anyString())).thenReturn(true);
        when(portal.buildPasswordResetLink(eq(INSTITUTE), anyString(), anyString()))
                .thenAnswer(inv -> linkFor(inv.getArgument(2)));
        when(portal.buildPasswordResetLinkTemplate(eq(INSTITUTE), anyString())).thenReturn(LINK_TEMPLATE);
        fx.templateOf(OWN_TEMPLATE, INSTITUTE);
        fx.templateOf(OTHER_TEMPLATE, OTHER_INSTITUTE);
        fx.templateOf(PLATFORM_TEMPLATE, "DEFAULT");

        teacher = fx.member(STAFF, "TEACHER");
        // A learner of the institute, and a learner of another institute with nothing in this one.
        learner = person(LEARNER, "stored-pw");
        fx.onRecordIn(LEARNER, INSTITUTE);
        fx.role(LEARNER, INSTITUTE, "STUDENT");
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

    private static String linkFor(String username) {
        return "https://portal.example.com/reset?username=" + username;
    }

    private LearnerPasswordResetController controller(String mode) {
        CredentialSendGuard guard = fx.guard(mode);
        return new LearnerPasswordResetController(
                new LearnerPasswordResetService(fx.authService, portal, sender, bindings, guard), guard);
    }

    /** The built-in mail when {@code delivery} is null, as the route reads a request without a mode. */
    private LearnerCredentialSendResult send(String mode, CustomUserDetails caller, String userId,
                                             CredentialDeliveryMode delivery, String templateId) {
        return controller(mode).send(caller, INSTITUTE, userId, null, delivery, templateId, null).getBody();
    }

    private PasswordResetLinkDTO link(String mode, CustomUserDetails caller, String userId) {
        return controller(mode).getLink(caller, INSTITUTE, userId).getBody();
    }

    /** Forgets what was called and written so far; what auth-service and the sender answer stays. */
    private void startAgain() {
        clearInvocations(fx.authService, fx.records, sender, bindings, portal);
        fx.clearLines();
    }

    private void verifyTemplateMailSent(UserDTO to, String templateId) {
        verify(sender).sendLearnerPasswordResetNotification(INSTITUTE, EMAIL, to, "name-" + to.getId(),
                linkFor("name-" + to.getId()), LINK_TEMPLATE, templateId);
    }

    private void verifyNothingSent() {
        verify(sender, never()).sendLearnerPasswordResetNotification(any(), any(), any(), any(), any(), any(), any());
        verify(portal, never()).sendCredForLMS(any(), any(), any());
        verify(portal, never()).buildPasswordResetLink(any(), any(), any());
    }

    /** Asks, and checks that the mail went out or the link was given. */
    private void askAndGet(Request request, String mode, CustomUserDetails caller, UserDTO person) {
        String id = person.getId();
        switch (request) {
            case BUILT_IN_MAIL -> {
                assertEquals(List.of("EMAIL"), send(mode, caller, id, null, null).getSentChannels(), mode);
                verify(portal).sendCredForLMS(INSTITUTE, null, id);
            }
            case OWN_MAIL -> {
                assertEquals(List.of("EMAIL"), send(mode, caller, id, OWN_WORDS, null).getSentChannels(), mode);
                verifyTemplateMailSent(person, null);
            }
            case THE_LINK -> {
                PasswordResetLinkDTO answer = link(mode, caller, id);
                assertEquals("name-" + id, answer.getUsername(), mode);
                assertEquals(linkFor("name-" + id), answer.getResetLink(), mode);
                assertEquals(LINK_TEMPLATE, answer.getResetLinkTemplate(), mode);
            }
        }
    }

    /** Both mails and the link, with every value of the switch, and no line is written. */
    private void assertAnswered(CustomUserDetails caller, UserDTO person) {
        for (Request request : Request.values()) {
            for (String mode : MODES) {
                startAgain();
                askAndGet(request, mode, caller, person);
                assertEquals(List.of(), fx.written(), request + " " + mode);
            }
        }
    }

    /**
     * Both mails and the link: off answers and writes nothing; log answers the same and writes one
     * line for each of {@code reasons}; enforce answers 403 with {@code sentence}, sends nothing
     * and writes the first of them.
     */
    private void assertRefused(CustomUserDetails caller, UserDTO person, String sentence, String... reasons) {
        String user = caller.getUserId();
        for (Request request : Request.values()) {
            startAgain();
            askAndGet(request, "off", caller, person);
            assertEquals(List.of(), fx.written(), request + " off");

            startAgain();
            askAndGet(request, "log", caller, person);
            assertEquals(Arrays.stream(reasons)
                    .map(r -> refusedLine(request.route, user, person.getId(), r, "log")).toList(), fx.written());

            startAgain();
            ForbiddenException refused = assertThrows(ForbiddenException.class,
                    () -> askAndGet(request, "enforce", caller, person), request.name());
            assertEquals(sentence, refused.getMessage());
            assertEquals(List.of(refusedLine(request.route, user, person.getId(), reasons[0], "enforce")),
                    fx.written());
            verifyNothingSent();
            verify(fx.authService, never()).getUsersCredentials(anyList());
        }
    }

    // ---- a rightful request -------------------------------------------------------------------

    @Test
    @DisplayName("staff send a learner of the institute the reset mail and read the link, with every value")
    void staffSendTheResetMailAndReadTheLink() {
        for (String mode : MODES) {
            LearnerCredentialSendResult builtIn = send(mode, teacher, LEARNER, null, null);
            assertEquals(List.of("EMAIL"), builtIn.getSentChannels(), mode);
            assertEquals("Sent using the system default email.", builtIn.getMessage(), mode);

            LearnerCredentialSendResult own = send(mode, teacher, LEARNER, OWN_WORDS, null);
            assertEquals(List.of("EMAIL"), own.getSentChannels(), mode);
            assertEquals("Password reset link sent on EMAIL.", own.getMessage(), mode);

            PasswordResetLinkDTO answer = link(mode, teacher, LEARNER);
            assertEquals("name-" + LEARNER, answer.getUsername(), mode);
            assertEquals(linkFor("name-" + LEARNER), answer.getResetLink(), mode);
            assertEquals(LINK_TEMPLATE, answer.getResetLinkTemplate(), mode);
        }
        verify(portal, times(3)).sendCredForLMS(INSTITUTE, null, LEARNER);
        verify(sender, times(3)).sendLearnerPasswordResetNotification(INSTITUTE, EMAIL, learner, "name-" + LEARNER,
                linkFor("name-" + LEARNER), LINK_TEMPLATE, null);
        // off and log use the username of the login fetched without naming anyone (own mail and link);
        // log and enforce ask for the staff member, also before the built-in mail.
        verify(fx.authService, times(4)).getUsersCredentials(List.of(LEARNER));
        verify(fx.authService, times(6)).getUsersCredentialsForViewer(List.of(LEARNER), STAFF);
        assertEquals(List.of(), fx.written());
    }

    @Test
    @DisplayName("a guardian for a teacher, colleagues for an admin: people the institute knows by a role only")
    void peopleKnownByTheirRole() {
        UserDTO guardian = person("guardian-1", "guardian-pw");
        fx.role("guardian-1", INSTITUTE, "PARENT");
        assertAnswered(teacher, guardian);

        CustomUserDetails admin = fx.member("admin-1", "ADMIN");
        for (String role : List.of("ADMIN", "TEACHER", "FRONT_DESK")) {
            UserDTO colleague = person("colleague-" + role, "pw-" + role);
            fx.role(colleague.getId(), INSTITUTE, role);
            assertAnswered(admin, colleague);
        }
    }

    @Test
    @DisplayName("a lead of the institute who holds no role anywhere, and a learner with no stored password")
    void aLeadAndAPersonWithoutAStoredPassword() {
        UserDTO lead = person("lead-1", "lead-pw");
        fx.onRecordIn("lead-1", INSTITUTE);
        assertAnswered(teacher, lead);

        fx.storedLogin(LEARNER, null);
        assertAnswered(teacher, learner);
    }

    // ---- the person ---------------------------------------------------------------------------

    @Test
    @DisplayName("a person of another institute: enforce sends nothing and gives no link; log and off do")
    void aPersonOfAnotherInstitute() {
        // off: nothing is looked up for a rule.
        send("off", teacher, STRANGER, OWN_WORDS, null);
        verifyNoInteractions(fx.records);
        verify(fx.authService, never()).getRoleMembershipsStrict(anyString());
        verify(fx.authService, never()).getUsersCredentialsForViewer(anyList(), anyString());

        // enforce: auth-service is asked for the person's roles and for nothing else.
        for (Request request : Request.values()) {
            startAgain();
            assertThrows(ForbiddenException.class, () -> askAndGet(request, "enforce", teacher, stranger));
            verify(fx.authService).getRoleMembershipsStrict(STRANGER);
            verifyNoMoreInteractions(fx.authService);
            verifyNoInteractions(sender, portal);
        }

        // Both rules look at the person: not of this institute, and of one where the caller is no staff.
        assertRefused(teacher, stranger, NOT_OF_THE_INSTITUTE, "not_member", "login_withheld");
    }

    @Test
    @DisplayName("a person the institute knows by a lead profile only is not of the institute")
    void aPersonKnownByALeadProfileOnly() {
        UserDTO visitor = person("visitor-1", "visitor-pw");
        fx.onlyALeadProfileIn("visitor-1", INSTITUTE);
        assertRefused(teacher, visitor, NOT_OF_THE_INSTITUTE, "not_member");
    }

    // ---- the login ----------------------------------------------------------------------------

    @Test
    @DisplayName("a staff member's login is not a teacher's to send or show, whatever the staff member's role")
    void aTeacherDoesNotSendAStaffMembersLogin() {
        for (String role : List.of("ADMIN", "TEACHER", "FRONT_DESK")) {
            UserDTO colleague = person("colleague-" + role, "pw-" + role);
            fx.role(colleague.getId(), INSTITUTE, role);
            assertRefused(teacher, colleague, NOT_TO_BE_SEEN, "login_withheld");
        }
    }

    @Test
    @DisplayName("a lead whose first role is in another institute, and a person whose roles have all ended")
    void aRowOfTheInstituteIsNotEnoughForALogin() {
        UserDTO lead = person("lead-2", "lead-pw");
        fx.onRecordIn("lead-2", INSTITUTE);
        fx.role("lead-2", OTHER_INSTITUTE, "STUDENT");
        assertRefused(teacher, lead, NOT_TO_BE_SEEN, "login_withheld");

        UserDTO former = person("former-1", "former-pw");
        fx.onRecordIn("former-1", INSTITUTE);
        fx.role("former-1", INSTITUTE, "STUDENT", "DELETED");
        assertRefused(teacher, former, NOT_TO_BE_SEEN, "login_withheld");
    }

    @Test
    @DisplayName("auth-service does not answer for the caller: log answers as off and writes it, enforce answers 503")
    void theLoginCannotBeChecked() {
        doThrow(new IllegalStateException("no answer")).when(fx.authService)
                .getUsersCredentialsForViewer(anyList(), anyString());
        for (Request request : Request.values()) {
            startAgain();
            askAndGet(request, "off", teacher, learner);
            assertEquals(List.of(), fx.written());

            startAgain();
            askAndGet(request, "log", teacher, learner);
            assertEquals(List.of(failedLine(request.route, STAFF, LEARNER, "IllegalStateException", "log")),
                    fx.written());

            startAgain();
            VacademyException answer = assertThrows(VacademyException.class,
                    () -> askAndGet(request, "enforce", teacher, learner));
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
            assertEquals(List.of(failedLine(request.route, STAFF, LEARNER, "IllegalStateException", "enforce")),
                    fx.written());
            verifyNothingSent();
            verify(fx.authService, never()).getUsersCredentials(anyList());
        }
    }

    // ---- the caller ---------------------------------------------------------------------------

    @Test
    @DisplayName("a platform super admin sends and reads the link for any person, with every value")
    void aPlatformSuperAdminPassesForAnyPerson() {
        CustomUserDetails operator = principal("operator-1");
        clientId(null);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            assertAnswered(operator, stranger);
            startAgain();
            for (String mode : MODES) {
                assertEquals(List.of("EMAIL"),
                        send(mode, operator, STRANGER, OWN_WORDS, OTHER_TEMPLATE).getSentChannels(), mode);
            }
            assertEquals(List.of(), fx.written());
        }
    }

    /**
     * A caller who is not staff of the institute: off and log give the answer, enforce answers 403
     * before anything is looked up. {@code more}: what the later rules write besides, with log.
     */
    private void assertAnswersAreForStaff(CustomUserDetails caller, String... more) {
        for (Request request : Request.values()) {
            startAgain();
            askAndGet(request, "off", caller, learner);
            assertEquals(List.of(), fx.written());

            startAgain();
            askAndGet(request, "log", caller, learner);
            assertEquals(refusedLine(request.route, caller.getUserId(), LEARNER, "not_staff", "log"),
                    fx.written().get(0));
            assertEquals(Arrays.stream(more)
                    .map(r -> refusedLine(request.route, caller.getUserId(), LEARNER, r, "log")).toList(),
                    fx.written().subList(1, fx.written().size()));

            startAgain();
            ForbiddenException refused = assertThrows(ForbiddenException.class,
                    () -> askAndGet(request, "enforce", caller, learner));
            assertEquals("Only staff of this institute can do this", refused.getMessage());
            assertEquals(List.of(refusedLine(request.route, caller.getUserId(), LEARNER, "not_staff", "enforce")),
                    fx.written());
            verifyNoInteractions(fx.authService, fx.records, sender, portal);
        }
    }

    @Test
    @DisplayName("a learner, and a learner who holds TEACHER from sign-up, do not send the mail or read the link")
    void aLearnerWithASelfAssignedTeacherRoleIsNotStaff() {
        assertAnswersAreForStaff(fx.member("learner-2", "STUDENT"), "login_withheld");

        fx.validator.active(INSTITUTE, "learner-3", "STUDENT", "TEACHER");
        assertAnswersAreForStaff(fx.member("learner-3", "STUDENT", "TEACHER"), "login_withheld");
    }

    @Test
    @DisplayName("staff signed in to another institute do not send the mail or read the link in this one")
    void staffOfAnotherInstitute() {
        clientId(OTHER_INSTITUTE);
        fx.role("teacher-2", OTHER_INSTITUTE, "TEACHER");
        assertAnswersAreForStaff(principal("teacher-2", "TEACHER"), "login_withheld");
        // Works in the institute named as well: only the staff rule stops them.
        assertAnswersAreForStaff(fx.member("teacher-3", "TEACHER"));
    }

    @Test
    @DisplayName("an admin and a custom role pass as staff")
    void anAdminAndACustomRoleAreStaff() {
        assertAnswered(fx.member("admin-1", "ADMIN"), learner);
        assertAnswered(fx.member("desk-1", "FRONT_DESK"), learner);
    }

    @Test
    @DisplayName("a custom role next to a learner role is staff here; answered only if auth-service gives the login")
    void aCustomRoleNextToALearnerRole() {
        CustomUserDetails desk = fx.member("desk-3", "STUDENT", "FRONT_DESK");
        fx.validator.active(INSTITUTE, "desk-3", "STUDENT", "FRONT_DESK");
        assertRefused(desk, learner, NOT_TO_BE_SEEN, "login_withheld");

        when(fx.authService.getUsersCredentialsForViewer(List.of(LEARNER), "desk-3"))
                .thenReturn(List.of(CredentialSendFixture.login(LEARNER, "stored-pw")));
        assertAnswered(desk, learner);
    }

    // ---- the template -------------------------------------------------------------------------

    /** off and log send with the template; enforce answers 403 and reads neither the person nor the login. */
    private void assertTemplateOfAnotherInstitute(String namedForThisSend) {
        startAgain();
        assertEquals(List.of("EMAIL"),
                send("off", teacher, LEARNER, OWN_WORDS, namedForThisSend).getSentChannels());
        verifyTemplateMailSent(learner, namedForThisSend);
        verify(fx.records, never()).ofTemplate(anyString());
        verify(sender, never()).templateIdForSend(any(), any(), any(), any());
        assertEquals(List.of(), fx.written());

        startAgain();
        assertEquals(List.of("EMAIL"),
                send("log", teacher, LEARNER, OWN_WORDS, namedForThisSend).getSentChannels());
        verifyTemplateMailSent(learner, namedForThisSend);
        assertEquals(List.of(refusedLine(SEND, STAFF, LEARNER, "other_institute_template", "log")), fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> send("enforce", teacher, LEARNER, OWN_WORDS, namedForThisSend));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(SEND, STAFF, LEARNER, "other_institute_template", "enforce")),
                fx.written());
        verifyNothingSent();
        verifyNoInteractions(fx.authService, portal);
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
                    .send(teacher, INSTITUTE, LEARNER, null, OWN_WORDS, null, both).getBody().getSentChannels(), mode);
        }
        assertEquals(List.of(), fx.written());

        bound.put(WHATSAPP, OTHER_TEMPLATE);
        for (String mode : List.of("off", "log")) {
            startAgain();
            assertEquals(List.of("EMAIL", "WHATSAPP"), controller(mode)
                    .send(teacher, INSTITUTE, LEARNER, null, OWN_WORDS, null, both).getBody().getSentChannels(), mode);
        }
        assertEquals(List.of(refusedLine(SEND, STAFF, LEARNER, "other_institute_template", "log")), fx.written());

        startAgain();
        assertThrows(ForbiddenException.class, () -> controller("enforce")
                .send(teacher, INSTITUTE, LEARNER, null, OWN_WORDS, null, both));
        assertEquals(List.of(refusedLine(SEND, STAFF, LEARNER, "other_institute_template", "enforce")),
                fx.written());
        verifyNothingSent();
    }

    @Test
    @DisplayName("the built-in mail uses no template of the institute, so none is looked up")
    void theBuiltInMailLooksUpNoTemplate() {
        bound.put(EMAIL, OTHER_TEMPLATE);
        for (String mode : MODES) {
            assertEquals(List.of("EMAIL"), send(mode, teacher, LEARNER, null, null).getSentChannels(), mode);
        }
        verify(portal, times(3)).sendCredForLMS(INSTITUTE, null, LEARNER);
        verify(fx.records, never()).ofTemplate(anyString());
        assertEquals(List.of(), fx.written());
    }

    @Test
    @DisplayName("choosing a template of another institute: off and log store it, enforce answers 403 and stores nothing")
    void choosingATemplateOfAnotherInstitute() {
        String route = CredentialSendGuard.PASSWORD_RESET_SET_TEMPLATE;
        controller("off").setTemplateConfig(teacher, INSTITUTE, EMAIL, OTHER_TEMPLATE);
        verify(bindings).set(EVENT, INSTITUTE, EMAIL, OTHER_TEMPLATE);
        assertEquals(List.of(), fx.written());

        startAgain();
        controller("log").setTemplateConfig(teacher, INSTITUTE, EMAIL, OTHER_TEMPLATE);
        verify(bindings).set(EVENT, INSTITUTE, EMAIL, OTHER_TEMPLATE);
        assertEquals(List.of(refusedLine(route, STAFF, "-", "other_institute_template", "log")), fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> controller("enforce").setTemplateConfig(teacher, INSTITUTE, EMAIL, OTHER_TEMPLATE));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(route, STAFF, "-", "other_institute_template", "enforce")), fx.written());
        verifyNoInteractions(bindings);

        // The institute's own, a platform template, and an id that names none (refused by the store itself).
        for (String template : List.of(OWN_TEMPLATE, PLATFORM_TEMPLATE, "template-gone")) {
            startAgain();
            for (String mode : MODES) {
                controller(mode).setTemplateConfig(teacher, INSTITUTE, WHATSAPP, template);
            }
            verify(bindings, times(3)).set(EVENT, INSTITUTE, WHATSAPP, template);
            assertEquals(List.of(), fx.written());
        }
    }
}
