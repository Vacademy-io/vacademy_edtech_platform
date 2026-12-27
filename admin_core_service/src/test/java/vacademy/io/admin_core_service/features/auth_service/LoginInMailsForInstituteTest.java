package vacademy.io.admin_core_service.features.auth_service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.admission.dto.AdmissionRequestDTO;
import vacademy.io.admin_core_service.features.admission.service.AdmissionService;
import vacademy.io.admin_core_service.features.applicant.entity.Applicant;
import vacademy.io.admin_core_service.features.applicant.entity.ApplicationStage;
import vacademy.io.admin_core_service.features.applicant.repository.ApplicantRepository;
import vacademy.io.admin_core_service.features.applicant.service.ApplicantService;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enrollment_credentials.service.EnrollmentCredentialsService;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.notification.dto.NotificationTemplateVariables;
import vacademy.io.admin_core_service.features.notification.entity.NotificationEventConfig;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.SendUniqueLinkService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgPartnerOnboardingService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.notification.dto.GenericEmailRequest;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The mails that show an account's login: the password is there when the institute that sends the mail is given it,
 * and otherwise the mail says it is the one the person already uses.
 */
class LoginInMailsForInstituteTest {

    private static final String INSTITUTE = "inst-1";
    private static final String PERSON = "guardian-1";
    private static final String IN_USE = "(the one you already use)";

    private final AuthService authService = mock(AuthService.class);
    private final NotificationService mails = mock(NotificationService.class);
    private final UserDTO account = person(null);

    @BeforeEach
    void theInstituteIsNotGivenTheLogin() {
        given(null);
    }

    private void given(String password) {
        when(authService.getUsersFromAuthServiceWithPasswordByUserId(PERSON, INSTITUTE)).thenReturn(person(password));
    }

    private static UserDTO person(String password) {
        UserDTO user = new UserDTO();
        user.setId(PERSON);
        user.setFullName("Meera");
        user.setUsername("meera");
        user.setEmail("meera@example.com");
        user.setPassword(password);
        return user;
    }

    private static UserDTO child() {
        UserDTO child = new UserDTO();
        child.setId("child-1");
        child.setFullName("Asha");
        return child;
    }

    private <T> T service(T service) throws Exception {
        for (Class<?> c = service.getClass(); c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(Autowired.class) && !Modifier.isFinal(f.getType().getModifiers())) {
                    f.setAccessible(true);
                    f.set(service, f.getType() == AuthService.class ? authService
                            : f.getType() == NotificationService.class ? mails : mock(f.getType()));
                }
            }
        }
        return service;
    }

    private String lastMail(String event, int times) {
        ArgumentCaptor<GenericEmailRequest> mail = ArgumentCaptor.forClass(GenericEmailRequest.class);
        verify(mails, org.mockito.Mockito.times(times)).sendGenericHtmlMailViaUnified(mail.capture(), eq(INSTITUTE),
                eq(event));
        return mail.getValue().getBody();
    }

    @Test
    @DisplayName("enquiry mail")
    void enquiry() throws Exception {
        AudienceService leads = service(new AudienceService());
        Audience form = new Audience();
        form.setId("form-1");
        form.setInstituteId(INSTITUTE);
        form.setCampaignName("Open day");

        ReflectionTestUtils.invokeMethod(leads, "sendEnquiryConfirmationEmail", account, child(), form, null, null);
        assertTrue(lastMail("ENQUIRY_FORM_SUBMISSION", 1).contains(IN_USE));

        given("their-pw");
        ReflectionTestUtils.invokeMethod(leads, "sendEnquiryConfirmationEmail", account, child(), form, null, null);
        String mail = lastMail("ENQUIRY_FORM_SUBMISSION", 2);
        assertTrue(mail.contains("their-pw"));
        assertFalse(mail.contains(IN_USE));

        // An account made with this enquiry: its first password, also when the lookup does not answer.
        when(authService.getUsersFromAuthServiceWithPasswordByUserId(PERSON, INSTITUTE))
                .thenThrow(new IllegalStateException("down"));
        ReflectionTestUtils.invokeMethod(leads, "sendEnquiryConfirmationEmail", person("first-pw"), child(), form,
                null, null);
        assertTrue(lastMail("ENQUIRY_FORM_SUBMISSION", 3).contains("first-pw"));
    }

    @Test
    @DisplayName("application mail")
    void application() throws Exception {
        ApplicantService applicants = service(new ApplicantService());
        UUID id = UUID.randomUUID();
        Applicant applicant = new Applicant();
        applicant.setTrackingId("T-1");
        when(((ApplicantRepository) ReflectionTestUtils.getField(applicants, "applicantRepository")).findById(id))
                .thenReturn(Optional.of(applicant));
        ApplicationStage stage = new ApplicationStage();
        stage.setId(UUID.randomUUID());

        ReflectionTestUtils.invokeMethod(applicants, "sendApplicationConfirmationEmail", id.toString(), INSTITUTE,
                stage, account, child(), null);
        assertTrue(lastMail("APPLICATION_FORM_SUBMISSION", 1).contains(IN_USE));

        given("their-pw");
        ReflectionTestUtils.invokeMethod(applicants, "sendApplicationConfirmationEmail", id.toString(), INSTITUTE,
                stage, account, child(), null);
        assertTrue(lastMail("APPLICATION_FORM_SUBMISSION", 2).contains("their-pw"));

        when(authService.getUsersFromAuthServiceWithPasswordByUserId(PERSON, INSTITUTE))
                .thenThrow(new IllegalStateException("down"));
        ReflectionTestUtils.invokeMethod(applicants, "sendApplicationConfirmationEmail", id.toString(), INSTITUTE,
                stage, account, child(), null);
        assertTrue(lastMail("APPLICATION_FORM_SUBMISSION", 3).contains(IN_USE));
    }

    @Test
    @DisplayName("admission mail")
    void admission() throws Exception {
        AdmissionService admissions = service(new AdmissionService());
        AdmissionRequestDTO request = new AdmissionRequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setFirstName("Asha");
        request.setFatherMobile("5550100");
        when(authService.getUserByMobileNumber("5550100")).thenReturn(account);
        when(authService.createUserFromAuthService(any(), eq(INSTITUTE), eq(false))).thenReturn(child());

        for (String password : new String[]{null, "their-pw"}) {
            given(password);
            Object people = ReflectionTestUtils.invokeMethod(admissions, "handleUserCreation", request);
            assertEquals(password == null ? IN_USE : password, ReflectionTestUtils.getField(people, "password"));
            assertEquals(true, ReflectionTestUtils.getField(people, "sendCredentials"));
        }
        ReflectionTestUtils.invokeMethod(admissions, "sendAdmissionWelcomeEmail", account, child(), true, IN_USE,
                INSTITUTE, null);
        String mail = lastMail("ADMISSION_FORM_SUBMISSION", 1);
        assertTrue(mail.contains(IN_USE));
        assertTrue(mail.contains("meera"));
    }

    @Test
    @DisplayName("the partner admin's welcome mail: the login as the institute that runs the programme is given it")
    void partnerWelcome() throws Exception {
        SubOrgPartnerOnboardingService partners = service(new SubOrgPartnerOnboardingService());
        Institute parent = new Institute();
        parent.setId(INSTITUTE);
        parent.setInstituteName("Parent");
        Institute partner = new Institute();
        partner.setId("partner-1");
        partner.setInstituteName("Partner");
        DynamicNotificationService templates =
                (DynamicNotificationService) ReflectionTestUtils.getField(partners, "dynamicNotificationService");
        Template template = new Template();
        template.setContent("{{user_name}} / {{user_password}}");
        when(templates.findEventConfig(any(), eq(INSTITUTE), any())).thenReturn(Optional.of(new NotificationEventConfig()));
        when(templates.resolveTemplate(any(), eq(INSTITUTE))).thenReturn(template);
        SendUniqueLinkService links =
                (SendUniqueLinkService) ReflectionTestUtils.getField(partners, "sendUniqueLinkService");
        ArgumentCaptor<NotificationTemplateVariables> values = ArgumentCaptor.forClass(NotificationTemplateVariables.class);
        when(links.buildVariablesMap(any(), values.capture())).thenReturn(Map.of());

        for (String password : new String[]{null, "their-pw"}) {
            given(password);
            ReflectionTestUtils.invokeMethod(partners, "sendWelcomeEmail", parent, partner, account, null, null, null);
            assertEquals("meera", values.getValue().getUserName());
            assertEquals(password == null ? IN_USE : password, values.getValue().getUserPassword());
        }
        verify(authService, org.mockito.Mockito.never()).getUsersCredentials(any());
    }

    @Test
    @DisplayName("the login text for a phone number: each account once, as the enrolment's institute is given it")
    void loginText() {
        EnrollmentCredentialsService texts = new EnrollmentCredentialsService();
        EntityManager database = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(database.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.<Object[]>of(new Object[]{PERSON, INSTITUTE}));
        ReflectionTestUtils.setField(texts, "entityManager", database);
        ReflectionTestUtils.setField(texts, "authService", authService);

        assertTrue(texts.buildCredentialsText("+91 55501 00100").contains("Username: meera\nPassword: " + IN_USE + "\n"));
        given("their-pw");
        assertTrue(texts.buildCredentialsText("+91 55501 00100").contains("Username: meera\nPassword: their-pw\n"));

        // Two enrolments of one person in two institutes: listed once.
        when(query.getResultList()).thenReturn(List.<Object[]>of(new Object[]{PERSON, INSTITUTE},
                new Object[]{PERSON, "inst-2"}));
        String text = texts.buildCredentialsText("+91 55501 00100");
        assertEquals(text.indexOf("Username:"), text.lastIndexOf("Username:"));

        // An account without a user name has no line to send.
        UserDTO nameless = person("x");
        nameless.setUsername(" ");
        when(query.getResultList()).thenReturn(List.<Object[]>of(new Object[][]{{PERSON, INSTITUTE}}));
        when(authService.getUsersFromAuthServiceWithPasswordByUserId(PERSON, INSTITUTE)).thenReturn(nameless);
        assertNull(texts.buildCredentialsText("+91 55501 00100"));
    }
}
