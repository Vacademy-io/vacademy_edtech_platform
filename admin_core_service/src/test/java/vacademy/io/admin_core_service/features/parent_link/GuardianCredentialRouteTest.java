package vacademy.io.admin_core_service.features.parent_link;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.learner.service.LearnerProfileEditGuard;
import vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture;
import vacademy.io.admin_core_service.features.learner_credentials.service.CredentialSendGuard;
import vacademy.io.admin_core_service.features.notification.entity.NotificationEventConfig;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.notification.repository.NotificationEventConfigRepository;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.parent_link.controller.ParentLinkController;
import vacademy.io.admin_core_service.features.parent_link.dto.ShareCredentialsResultDTO;
import vacademy.io.admin_core_service.features.parent_link.service.ParentLinkService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeast;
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
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.failedLine;
import static vacademy.io.admin_core_service.features.learner_credentials.CredentialSendFixture.refusedLine;

/**
 * POST /admin-core-service/parent-link/v1/share-credentials, GET .../v1/export-credentials and
 * POST .../v1/credential-template, from the controller down to what is asked of auth-service, handed
 * to the sender and stored, with the three values of security.credential-sends.mode. The real guard,
 * validator and role-row test run.
 */
class GuardianCredentialRouteTest {

    private static final String SHARE = CredentialSendGuard.GUARDIAN_SHARE_CREDENTIALS;
    private static final String EXPORT = CredentialSendGuard.GUARDIAN_EXPORT_CREDENTIALS;
    private static final String SET_TEMPLATE = CredentialSendGuard.GUARDIAN_SET_TEMPLATE;
    private static final String STAFF = "staff-1";
    private static final String STUDENT = "student-1";
    private static final String GUARDIAN = "guardian-1";
    private static final String OTHER_STUDENT = "student-b";
    private static final String OTHER_GUARDIAN = "guardian-b";
    private static final String OWN_TEMPLATE = "template-own";
    private static final String OTHER_TEMPLATE = "template-b";
    private static final String HEADER =
            "Guardian Name,Guardian Username,Guardian Password,Guardian Email,Linked Students,Student Emails\n";

    private CredentialSendFixture fx;
    private DynamicNotificationService sender;
    private StudentSessionInstituteGroupMappingRepository enrolments;
    private InstituteStudentRepository students;
    private InstituteRepository institutes;
    private TemplateRepository templates;
    private NotificationEventConfigRepository bindings;
    /** The template bound for the guardian mail of the institute. */
    private String boundTemplate = OWN_TEMPLATE;
    private CustomUserDetails teacher;
    private CustomUserDetails admin;

    @BeforeEach
    void setUp() {
        fx = new CredentialSendFixture();
        sender = mock(DynamicNotificationService.class);
        enrolments = mock(StudentSessionInstituteGroupMappingRepository.class);
        students = mock(InstituteStudentRepository.class);
        institutes = mock(InstituteRepository.class);
        // Every template id names a template; whose it is, the record lookup says.
        templates = mock(TemplateRepository.class);
        when(templates.findById(anyString())).thenReturn(Optional.of(new Template()));
        bindings = mock(NotificationEventConfigRepository.class);
        // No setting saved: the mail goes to the student's address.
        when(institutes.findById(anyString())).thenReturn(Optional.empty());
        when(sender.templateIdForSend(eq(NotificationEventType.GUARDIAN_ACCOUNT_CREATED), eq(INSTITUTE),
                eq(NotificationTemplateType.EMAIL), isNull())).thenAnswer(inv -> boundTemplate);
        fx.templateOf(OWN_TEMPLATE, INSTITUTE);
        fx.templateOf(OTHER_TEMPLATE, OTHER_INSTITUTE);
        teacher = fx.member(STAFF, "TEACHER");
        admin = fx.member("admin-1", "ADMIN");

        // A learner of the institute, and their guardian with a parent role there.
        learnerOf(INSTITUTE, STUDENT, GUARDIAN, "guardian-pw");
        fx.role(GUARDIAN, INSTITUTE, "PARENT");
        // The same in another institute, with nothing in this one.
        learnerOf(OTHER_INSTITUTE, OTHER_STUDENT, OTHER_GUARDIAN, "their-pw");
        fx.role(OTHER_GUARDIAN, OTHER_INSTITUTE, "PARENT");
    }

    @AfterEach
    void tearDown() {
        fx.close();
    }

    /** A learner of the institute and their guardian, whose roles are up to the test. */
    private void learnerOf(String instituteId, String studentId, String guardianId, String guardianPassword) {
        fx.person(studentId).setLinkedParentId(guardianId);
        fx.onRecordIn(studentId, instituteId);
        fx.role(studentId, instituteId, "STUDENT");
        fx.person(guardianId);
        fx.storedLogin(guardianId, guardianPassword);
    }

    private ParentLinkController controller(String mode) {
        ParentLinkService service = new ParentLinkService();
        ReflectionTestUtils.setField(service, "authService", fx.authService);
        ReflectionTestUtils.setField(service, "ssigmRepository", enrolments);
        ReflectionTestUtils.setField(service, "studentRepository", students);
        ReflectionTestUtils.setField(service, "instituteRepository", institutes);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "dynamicNotificationService", sender);
        ReflectionTestUtils.setField(service, "templateRepository", templates);
        ReflectionTestUtils.setField(service, "notificationEventConfigRepository", bindings);
        ReflectionTestUtils.setField(service, "learnerProfileEditGuard", new LearnerProfileEditGuard(fx.authService));
        ReflectionTestUtils.setField(service, "credentialSendGuard", fx.guard(mode));
        ParentLinkController controller = new ParentLinkController();
        ReflectionTestUtils.setField(controller, "learnerProfileEditGuard",
                new LearnerProfileEditGuard(fx.authService));
        ReflectionTestUtils.setField(controller, "parentLinkService", service);
        ReflectionTestUtils.setField(controller, "instituteAccessValidator", fx.validator);
        ReflectionTestUtils.setField(controller, "credentialSendGuard", fx.guard(mode));
        return controller;
    }

    private ShareCredentialsResultDTO share(String mode, CustomUserDetails caller, String studentId) {
        return controller(mode).shareCredentials(caller, INSTITUTE, studentId, null).getBody();
    }

    private String export(String mode, CustomUserDetails caller) {
        return new String(controller(mode).exportCredentials(caller, INSTITUTE).getBody(), StandardCharsets.UTF_8);
    }

    /** Forgets what was called and written so far; what auth-service and the sender answer stays. */
    private void startAgain() {
        clearInvocations(fx.authService, fx.records, sender, bindings);
        fx.clearLines();
    }

    /** Asks, and checks that the guardian's login went out to the student's address. */
    private void shareAndSend(String mode, CustomUserDetails caller, String studentId, String guardianId,
                              String password) {
        ShareCredentialsResultDTO answer = share(mode, caller, studentId);
        assertTrue(answer.isSent(), mode);
        assertEquals("STUDENT", answer.getRecipient(), mode);
        assertEquals(studentId + "@example.com", answer.getRecipientEmail(), mode);
        verify(sender).sendGuardianAccountCreatedNotification(INSTITUTE, "Person " + guardianId,
                "name-" + guardianId, guardianId + "@example.com", password, "Person " + studentId,
                studentId + "@example.com", "STUDENT");
    }

    private void verifyNothingSent() {
        verify(sender, never()).sendGuardianAccountCreatedNotification(any(), any(), any(), any(), any(), any(),
                any(), any());
    }

    /** Sent with every value of the switch, and no line is written. */
    private void assertSent(CustomUserDetails caller, String studentId, String guardianId, String password) {
        for (String mode : MODES) {
            startAgain();
            shareAndSend(mode, caller, studentId, guardianId, password);
            assertEquals(List.of(), fx.written(), guardianId + " " + mode);
        }
    }

    /**
     * off sends and writes nothing; log sends the same and writes one line; enforce answers 403,
     * sends nothing, writes the line and reads no other login.
     */
    private void assertWithheld(CustomUserDetails caller, String studentId, String guardianId, String password) {
        String user = caller.getUserId();
        startAgain();
        shareAndSend("off", caller, studentId, guardianId, password);
        assertEquals(List.of(), fx.written(), guardianId);

        startAgain();
        shareAndSend("log", caller, studentId, guardianId, password);
        assertEquals(List.of(refusedLine(SHARE, user, studentId, guardianId, "login_withheld", "log")),
                fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> share("enforce", caller, studentId), guardianId);
        assertEquals("You cannot send this person's login details", refused.getMessage());
        assertEquals(List.of(refusedLine(SHARE, user, studentId, guardianId, "login_withheld", "enforce")),
                fx.written());
        verifyNothingSent();
        verify(fx.authService, never()).getUsersCredentials(anyList());
    }

    // ---- share-credentials: the guardian ----------------------------------------------------------

    @Test
    @DisplayName("staff send the login of a guardian who holds a parent role in the institute, with every value")
    void staffSendTheGuardiansLogin() {
        assertSent(teacher, STUDENT, GUARDIAN, "guardian-pw");
        assertSent(admin, STUDENT, GUARDIAN, "guardian-pw");

        // off fetches the login without naming anyone, enforce for the staff member only, log both ways.
        startAgain();
        for (String mode : MODES) {
            share(mode, teacher, STUDENT);
        }
        verify(fx.authService, times(2)).getUsersCredentials(List.of(GUARDIAN));
        verify(fx.authService, times(2)).getUsersCredentialsForViewer(List.of(GUARDIAN), STAFF);
    }

    @Test
    @DisplayName("a guardian who holds a role in another institute only: not to be sent, by a teacher or an admin")
    void aGuardianWithARoleInAnotherInstituteOnly() {
        learnerOf(INSTITUTE, "student-2", "guardian-2", "pw-2");
        fx.role("guardian-2", OTHER_INSTITUTE, "PARENT");
        assertWithheld(teacher, "student-2", "guardian-2", "pw-2");
        assertWithheld(admin, "student-2", "guardian-2", "pw-2");
    }

    @Test
    @DisplayName("a guardian who is an admin of the institute: not to be sent by a teacher, sent by an admin")
    void aGuardianWhoIsAnAdminOfTheInstitute() {
        learnerOf(INSTITUTE, "student-3", "guardian-3", "pw-3");
        fx.role("guardian-3", INSTITUTE, "ADMIN");
        assertWithheld(teacher, "student-3", "guardian-3", "pw-3");
        assertSent(admin, "student-3", "guardian-3", "pw-3");

        // A parent role next to it changes nothing.
        fx.role("guardian-3", INSTITUTE, "PARENT");
        assertWithheld(teacher, "student-3", "guardian-3", "pw-3");
        assertSent(admin, "student-3", "guardian-3", "pw-3");
    }

    @Test
    @DisplayName("a guardian who is a parent here and staff in another institute: not to be sent by an admin of this one")
    void aGuardianWhoIsStaffInAnotherInstitute() {
        learnerOf(INSTITUTE, "student-4", "guardian-4", "pw-4");
        fx.role("guardian-4", INSTITUTE, "PARENT");
        fx.role("guardian-4", OTHER_INSTITUTE, "TEACHER");
        assertWithheld(admin, "student-4", "guardian-4", "pw-4");
    }

    @Test
    @DisplayName("a guardian who holds no role anywhere is not to be sent, although the institute has their form response")
    void aGuardianWithoutARole() {
        learnerOf(INSTITUTE, "student-5", "guardian-5", "pw-5");
        fx.onRecordIn("guardian-5", INSTITUTE);
        assertWithheld(admin, "student-5", "guardian-5", "pw-5");
    }

    @Test
    @DisplayName("a guardian whose password is not stored: the message goes out without one, with every value")
    void aGuardianWithoutAStoredPassword() {
        fx.storedLogin(GUARDIAN, null);
        assertSent(teacher, STUDENT, GUARDIAN, null);
    }

    @Test
    @DisplayName("auth-service does not answer for the caller: log sends as off and writes it, enforce answers 503")
    void theLoginCannotBeChecked() {
        doThrow(new IllegalStateException("no answer")).when(fx.authService)
                .getUsersCredentialsForViewer(anyList(), anyString());

        shareAndSend("log", teacher, STUDENT, GUARDIAN, "guardian-pw");
        assertEquals(List.of(failedLine(SHARE, STAFF, STUDENT, GUARDIAN, "IllegalStateException", "log")),
                fx.written());

        startAgain();
        VacademyException answer = assertThrows(VacademyException.class, () -> share("enforce", teacher, STUDENT));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
        assertEquals(List.of(failedLine(SHARE, STAFF, STUDENT, GUARDIAN, "IllegalStateException", "enforce")),
                fx.written());
        verifyNothingSent();
        verify(fx.authService, never()).getUsersCredentials(anyList());
    }

    // ---- share-credentials: the student and the template -------------------------------------------

    @Test
    @DisplayName("a learner of another institute: enforce reads no login and sends nothing; log and off send it")
    void aLearnerOfAnotherInstitute() {
        // off: the message goes out; nothing is looked up for a rule.
        shareAndSend("off", teacher, OTHER_STUDENT, OTHER_GUARDIAN, "their-pw");
        verifyNoInteractions(fx.records);
        verify(fx.authService, never()).getRoleMembershipsStrict(anyString());
        verify(fx.authService, never()).getUsersCredentialsForViewer(anyList(), anyString());
        assertEquals(List.of(), fx.written());

        // log: the same message, and a line for each rule: the student and the guardian's login.
        startAgain();
        shareAndSend("log", teacher, OTHER_STUDENT, OTHER_GUARDIAN, "their-pw");
        assertEquals(List.of(refusedLine(SHARE, STAFF, OTHER_STUDENT, "-", "not_member", "log"),
                refusedLine(SHARE, STAFF, OTHER_STUDENT, OTHER_GUARDIAN, "login_withheld", "log")), fx.written());

        // enforce: 403. auth-service is asked which institutes the learner has a role in, and
        // for nothing else: not for the learner, the guardian or the login.
        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> share("enforce", teacher, OTHER_STUDENT));
        assertEquals("This person does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(SHARE, STAFF, OTHER_STUDENT, "-", "not_member", "enforce")), fx.written());
        verify(fx.authService).getRoleMembershipsStrict(OTHER_STUDENT);
        verifyNoMoreInteractions(fx.authService);
        verifyNoInteractions(sender);
    }

    @Test
    @DisplayName("a student the institute knows by a lead profile only is not of the institute")
    void aStudentKnownByALeadProfileOnly() {
        fx.onlyALeadProfileIn(OTHER_STUDENT, INSTITUTE);
        shareAndSend("log", teacher, OTHER_STUDENT, OTHER_GUARDIAN, "their-pw");
        assertEquals(refusedLine(SHARE, STAFF, OTHER_STUDENT, "-", "not_member", "log"), fx.written().get(0));

        startAgain();
        assertThrows(ForbiddenException.class, () -> share("enforce", teacher, OTHER_STUDENT));
        assertEquals(List.of(refusedLine(SHARE, STAFF, OTHER_STUDENT, "-", "not_member", "enforce")), fx.written());
        verifyNothingSent();
    }

    @Test
    @DisplayName("a bound template of another institute: enforce sends nothing; log and off send it")
    void aBoundTemplateOfAnotherInstitute() {
        boundTemplate = OTHER_TEMPLATE;

        shareAndSend("off", teacher, STUDENT, GUARDIAN, "guardian-pw");
        verify(fx.records, never()).ofTemplate(anyString());
        assertEquals(List.of(), fx.written());

        startAgain();
        shareAndSend("log", teacher, STUDENT, GUARDIAN, "guardian-pw");
        assertEquals(List.of(refusedLine(SHARE, STAFF, STUDENT, "-", "other_institute_template", "log")),
                fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class, () -> share("enforce", teacher, STUDENT));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(SHARE, STAFF, STUDENT, "-", "other_institute_template", "enforce")),
                fx.written());
        verifyNothingSent();
        verifyNoInteractions(fx.authService);
    }

    @Test
    @DisplayName("choosing a template of another institute: off and log store it, enforce answers 403 and stores nothing")
    void choosingATemplateOfAnotherInstitute() {
        controller("off").setCredentialTemplate(teacher, INSTITUTE, OTHER_TEMPLATE);
        assertEquals(List.of(OTHER_TEMPLATE), storedTemplates());
        verify(fx.records, never()).ofTemplate(anyString());
        assertEquals(List.of(), fx.written());

        startAgain();
        controller("log").setCredentialTemplate(teacher, INSTITUTE, OTHER_TEMPLATE);
        assertEquals(List.of(OTHER_TEMPLATE), storedTemplates());
        assertEquals(List.of(refusedLine(SET_TEMPLATE, STAFF, "-", "other_institute_template", "log")), fx.written());

        startAgain();
        ForbiddenException refused = assertThrows(ForbiddenException.class,
                () -> controller("enforce").setCredentialTemplate(teacher, INSTITUTE, OTHER_TEMPLATE));
        assertEquals("This template does not belong to this institute", refused.getMessage());
        assertEquals(List.of(refusedLine(SET_TEMPLATE, STAFF, "-", "other_institute_template", "enforce")),
                fx.written());
        assertEquals(List.of(), storedTemplates());

        // The institute's own and a platform template are stored with every value.
        fx.templateOf("template-platform", "DEFAULT");
        for (String template : List.of(OWN_TEMPLATE, "template-platform")) {
            for (String mode : MODES) {
                startAgain();
                controller(mode).setCredentialTemplate(teacher, INSTITUTE, template);
                assertEquals(List.of(template), storedTemplates(), template + " " + mode);
                assertEquals(List.of(), fx.written(), template + " " + mode);
            }
        }
    }

    /** The templates bound for the guardian mail since the last {@link #startAgain}. */
    private List<String> storedTemplates() {
        ArgumentCaptor<NotificationEventConfig> stored = ArgumentCaptor.forClass(NotificationEventConfig.class);
        verify(bindings, atLeast(0)).save(stored.capture());
        return stored.getAllValues().stream().map(NotificationEventConfig::getTemplateId).toList();
    }

    @Test
    @DisplayName("a learner with no guardian, or no address to send to, is answered the same with every value")
    void answersWithoutASend() {
        // One learner with no guardian, one whose record has no address.
        fx.person("student-6");
        fx.onRecordIn("student-6", INSTITUTE);
        learnerOf(INSTITUTE, "student-7", "guardian-7", "pw-7");
        UserDTO withoutAddress = fx.person("student-7");
        withoutAddress.setLinkedParentId("guardian-7");
        withoutAddress.setEmail(null);

        for (String mode : MODES) {
            VacademyException none = assertThrows(VacademyException.class, () -> share(mode, teacher, "student-6"),
                    mode);
            assertEquals("No guardian is linked to this student", none.getMessage(), mode);

            // No address: the answer names the party and the reason, and gives no address.
            ShareCredentialsResultDTO answer = share(mode, teacher, "student-7");
            assertFalse(answer.isSent(), mode);
            assertEquals("STUDENT", answer.getRecipient(), mode);
            assertNull(answer.getRecipientEmail(), mode);
            assertEquals("This student has no email address on file.", answer.getReason(), mode);
        }
        // No login is read for either; the tests above show the read and the send.
        verify(fx.authService, never()).getUsersCredentials(anyList());
        verify(fx.authService, never()).getUsersCredentialsForViewer(anyList(), anyString());
        verifyNothingSent();
        assertEquals(List.of(), fx.written());
    }

    @Test
    @DisplayName("a platform super admin who works in the institute sends for any student and gets every login in the file")
    void aPlatformSuperAdmin() {
        // Both routes ask for a staff role in the institute first, also of a platform super admin.
        CustomUserDetails operator = fx.member("operator-1", "TEACHER");
        String file = HEADER + row(OTHER_GUARDIAN, "their-pw", OTHER_STUDENT);
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("operator-1")) {
            assertSent(operator, OTHER_STUDENT, OTHER_GUARDIAN, "their-pw");
            enrolled(List.of(OTHER_STUDENT), List.of(OTHER_GUARDIAN));
            for (String mode : MODES) {
                assertEquals(file, export(mode, operator), mode);
            }
            assertEquals(List.of(), fx.written());
        }
        // The same person without a place on the allowlist.
        assertThrows(ForbiddenException.class, () -> share("enforce", operator, OTHER_STUDENT));
        assertEquals(HEADER + row(OTHER_GUARDIAN, "", OTHER_STUDENT), export("enforce", operator));
    }

    // ---- export-credentials ---------------------------------------------------------------------

    /** Enrolled learners of the institute, each with the guardian at the same place in the other list. */
    private void enrolled(List<String> studentIds, List<String> guardianIds) {
        List<Student> rows = new ArrayList<>();
        for (int i = 0; i < studentIds.size(); i++) {
            Student student = new Student();
            student.setUserId(studentIds.get(i));
            student.setGuardianUserId(guardianIds.get(i));
            rows.add(student);
        }
        when(enrolments.findDistinctUserIdsByInstituteAndStatus(INSTITUTE, List.of("ACTIVE"))).thenReturn(studentIds);
        when(students.findByUserIdInAndGuardianUserIdIsNotNull(studentIds)).thenReturn(rows);
        when(fx.authService.getUsersFromAuthServiceByUserIds(guardianIds)).thenReturn(people(guardianIds));
        when(fx.authService.getUsersFromAuthServiceByUserIds(studentIds)).thenReturn(people(studentIds));
        startAgain();
    }

    private static List<UserDTO> people(List<String> userIds) {
        return userIds.stream().map(id -> {
            UserDTO user = new UserDTO();
            user.setId(id);
            user.setFullName("Person " + id);
            user.setUsername("name-" + id);
            user.setEmail(id + "@example.com");
            return user;
        }).toList();
    }

    private static String row(String guardianId, String password, String studentId) {
        return "\"Person " + guardianId + "\",\"name-" + guardianId + "\",\"" + password + "\",\"" + guardianId
                + "@example.com\",\"Person " + studentId + "\",\"" + studentId + "@example.com\"\n";
    }

    private static String withheldLine(String user, String mode, int withheld, int of) {
        return refusedLine(EXPORT, user, "-", "-", "login_withheld", mode) + " withheld=" + withheld + " of=" + of;
    }

    @Test
    @DisplayName("the file of logins the staff member may all see is the same with every value")
    void theFileOfLoginsTheStaffMemberMaySee() {
        fx.storedLogin("guardian-2", "pw-2");
        fx.role("guardian-2", INSTITUTE, "PARENT");
        List<String> guardians = List.of(GUARDIAN, "guardian-2");
        enrolled(List.of(STUDENT, "student-2"), guardians);
        String file = HEADER + row(GUARDIAN, "guardian-pw", STUDENT) + row("guardian-2", "pw-2", "student-2");

        for (String mode : MODES) {
            assertEquals(file, export(mode, teacher), mode);
        }
        // off fetches the logins without naming anyone, enforce for the staff member only, log both
        // ways; each time in one call for the whole file.
        verify(fx.authService, times(2)).getUsersCredentials(guardians);
        verify(fx.authService, times(2)).getUsersCredentialsShownTo(anyList(), eq(STAFF));
        assertEquals(List.of(), fx.written());
    }

    /**
     * Five guardians: a parent here; one with a role in another institute only; an admin of the
     * institute; one with no role anywhere; a parent here whose password is not stored.
     */
    private void fiveGuardians() {
        fx.storedLogin("guardian-2", "pw-2");
        fx.role("guardian-2", OTHER_INSTITUTE, "PARENT");
        fx.storedLogin("guardian-3", "pw-3");
        fx.role("guardian-3", INSTITUTE, "ADMIN");
        fx.storedLogin("guardian-4", "pw-4");
        fx.storedLogin("guardian-5", null);
        fx.role("guardian-5", INSTITUTE, "PARENT");
        enrolled(List.of(STUDENT, "student-2", "student-3", "student-4", "student-5"),
                List.of(GUARDIAN, "guardian-2", "guardian-3", "guardian-4", "guardian-5"));
    }

    /** The file of the five, with these passwords for the second, third and fourth. */
    private static String fileOfFive(String second, String third, String fourth) {
        return HEADER + row(GUARDIAN, "guardian-pw", STUDENT) + row("guardian-2", second, "student-2")
                + row("guardian-3", third, "student-3") + row("guardian-4", fourth, "student-4")
                + row("guardian-5", "", "student-5");
    }

    @Test
    @DisplayName("a file with logins the caller may not see: log gives the file of off and one line, enforce leaves them empty")
    void aFileWithLoginsTheCallerMayNotSee() {
        fiveGuardians();
        String whole = fileOfFive("pw-2", "pw-3", "pw-4");

        for (CustomUserDetails caller : List.of(teacher, admin)) {
            // The institute's admin is among them: withheld from a teacher, given to an admin.
            boolean isAdmin = caller == admin;
            int withheld = isAdmin ? 2 : 3;
            String user = caller.getUserId();

            startAgain();
            assertEquals(whole, export("off", caller));
            verify(fx.authService, never()).getUsersCredentialsShownTo(anyList(), anyString());
            assertEquals(List.of(), fx.written());

            startAgain();
            assertEquals(whole, export("log", caller));
            assertEquals(List.of(withheldLine(user, "log", withheld, 5)), fx.written());

            // enforce: the rows stay, with their usernames and an empty password cell. The person
            // without a stored password is not counted.
            startAgain();
            assertEquals(fileOfFive("", isAdmin ? "pw-3" : "", ""), export("enforce", caller));
            assertEquals(List.of(withheldLine(user, "enforce", withheld, 5)), fx.written());
            verify(fx.authService, never()).getUsersCredentials(anyList());
        }
    }

    @Test
    @DisplayName("auth-service does not answer for the caller: log gives the file of off, enforce answers 503")
    void theFileCannotBeChecked() {
        fiveGuardians();
        doThrow(new IllegalStateException("no answer")).when(fx.authService)
                .getUsersCredentialsShownTo(anyList(), anyString());

        assertEquals(fileOfFive("pw-2", "pw-3", "pw-4"), export("log", teacher));
        assertEquals(List.of(failedLine(EXPORT, STAFF, "-", "-", "IllegalStateException", "log")), fx.written());

        startAgain();
        VacademyException answer = assertThrows(VacademyException.class, () -> export("enforce", teacher));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, answer.getStatus());
        assertEquals(List.of(failedLine(EXPORT, STAFF, "-", "-", "IllegalStateException", "enforce")), fx.written());
        verify(fx.authService, never()).getUsersCredentials(anyList());
    }

    @Test
    @DisplayName("an institute with no enrolled learner gets the empty file and no login is asked for")
    void anInstituteWithNoGuardians() {
        when(enrolments.findDistinctUserIdsByInstituteAndStatus(INSTITUTE, List.of("ACTIVE"))).thenReturn(List.of());
        startAgain();
        for (String mode : MODES) {
            assertEquals(HEADER, export(mode, teacher), mode);
        }
        verifyNoInteractions(fx.authService);
        assertEquals(List.of(), fx.written());
    }
}
