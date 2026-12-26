package vacademy.io.admin_core_service.features.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.features.admin_activity_logs.aspect.AuditableAspect;
import vacademy.io.admin_core_service.features.admin_activity_logs.async.AsyncAuditDispatcher;
import vacademy.io.admin_core_service.features.admin_activity_logs.config.AuditProperties;
import vacademy.io.admin_core_service.features.admin_activity_logs.entity.AdminActivityLog;
import vacademy.io.admin_core_service.features.admin_activity_logs.repository.AdminActivityLogRepository;
import vacademy.io.admin_core_service.features.admin_activity_logs.service.PayloadRedactor;
import vacademy.io.admin_core_service.features.admin_activity_logs.util.AuditSpelEvaluator;
import vacademy.io.admin_core_service.features.notification.controller.CommunicationResendController;
import vacademy.io.admin_core_service.features.notification.dto.ResendCommunicationRequest;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendResponse;
import vacademy.io.admin_core_service.features.notification.service.CommunicationResendService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A resend leaves a row in the activity log that says who resent which message, on which channel and to
 * whom. What the message holds goes out with the send and is not in the row. The controller, its annotation
 * and the aspect are the real ones; the database and the send are stand-ins.
 */
@SpringJUnitConfig(CommunicationResendActivityLogTest.TestConfig.class)
class CommunicationResendActivityLogTest {

    private static final String PASSWORD = "Sunny#4821";

    @Autowired
    private CommunicationResendController controller;

    @MockBean
    private AdminActivityLogRepository rows;

    @MockBean
    private AsyncAuditDispatcher asyncAuditDispatcher;

    @MockBean
    private NotificationService notifications;

    private CustomUserDetails staff;

    @BeforeEach
    void signIn() {
        User user = new User();
        user.setId("staff-1");
        user.setFullName("Person Nine");
        user.setUsername("person-9");
        staff = new CustomUserDetails(user, "inst-1", List.of());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin-core-service/v1/communication/resend");
        request.addHeader("clientId", "inst-1");
        request.setAttribute("user", staff);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(notifications.sendUnified(any())).thenReturn(answer(1, 0));
    }

    @AfterEach
    void signOut() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("an email: the row names the message and the person, not the subject or the text")
    void email() throws Exception {
        controller.resend(emailResend(), staff);

        AdminActivityLog row = row();
        assertThat(row.getDescription()).isEqualTo("resent email to Person One (person-1@example.com)");
        assertWhoAndWhich(row, "log-2");
        assertHoldsNoneOf(row, PASSWORD, "Your login", "asha21", "<p>");
        UnifiedSendRequest.SendOptions sent = sent().getOptions();
        assertThat(sent.getEmailSubject()).isEqualTo("Your login, asha21");
        assertThat(sent.getEmailBody()).isEqualTo("<p>Password: " + PASSWORD + "</p>");
    }

    @Test
    @DisplayName("WhatsApp: the row names the template and the person, not the values")
    void whatsapp() throws Exception {
        controller.resend(ResendCommunicationRequest.builder().instituteId("inst-1").channel("WHATSAPP")
                .sourceLogId("log-1").templateName("login_details").languageCode("en")
                .recipient("919876543210").recipientUserId("user-1").recipientName("Person One")
                .headerType("IMAGE").headerUrl("https://files.example.com/card.png")
                .variables(Map.of("1", "asha21", "2", PASSWORD)).variablesChanged(true).build(), staff);

        AdminActivityLog row = row();
        assertThat(row.getDescription()).isEqualTo(
                "resent WhatsApp template login_details to Person One (919876543210) with edited variables");
        assertWhoAndWhich(row, "log-1");
        assertHoldsNoneOf(row, PASSWORD, "asha21", "card.png");
        assertThat(sent().getRecipients().get(0).getVariables()).containsEntry("2", PASSWORD);
    }

    @Test
    @DisplayName("a send that is refused leaves no row")
    void refused() {
        when(notifications.sendUnified(any())).thenReturn(answer(0, 1));

        controller.resend(emailResend(), staff);

        verify(rows, never()).save(any());
    }

    private static ResendCommunicationRequest emailResend() {
        return ResendCommunicationRequest.builder().instituteId("inst-1").channel("EMAIL")
                .sourceLogId("log-2").templateName("Login mail")
                .recipient("person-1@example.com").recipientUserId("user-1").recipientName("Person One")
                .emailSubject("Your login, asha21").emailBody("<p>Password: " + PASSWORD + "</p>").build();
    }

    private static void assertWhoAndWhich(AdminActivityLog row, String message) {
        assertThat(row.getInstituteId()).isEqualTo("inst-1");
        assertThat(row.getActorId()).isEqualTo("staff-1");
        assertThat(row.getActorName()).isEqualTo("Person Nine");
        assertThat(row.getEntityType()).isEqualTo("COMMUNICATION");
        assertThat(row.getAction()).isEqualTo("RESEND");
        assertThat(row.getEntityId()).isEqualTo(message);
    }

    /** In no column of the row. */
    private static void assertHoldsNoneOf(AdminActivityLog row, String... parts) throws Exception {
        assertThat(row.getRequestPayload()).isNull();
        assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(row)).doesNotContain(parts);
    }

    private AdminActivityLog row() {
        ArgumentCaptor<AdminActivityLog> row = ArgumentCaptor.forClass(AdminActivityLog.class);
        verify(rows).save(row.capture());
        return row.getValue();
    }

    private UnifiedSendRequest sent() {
        ArgumentCaptor<UnifiedSendRequest> sent = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notifications).sendUnified(sent.capture());
        return sent.getValue();
    }

    private static UnifiedSendResponse answer(int accepted, int failed) {
        UnifiedSendResponse answer = new UnifiedSendResponse();
        answer.setTotal(1);
        answer.setAccepted(accepted);
        answer.setFailed(failed);
        answer.setStatus("COMPLETED");
        return answer;
    }

    // Not a @Configuration: the application scans vacademy.io.* and would load it into its own tests.
    @EnableAspectJAutoProxy
    static class TestConfig {

        @Bean
        CommunicationResendService communicationResendService(NotificationService notifications) {
            return new CommunicationResendService(notifications);
        }

        @Bean
        CommunicationResendController communicationResendController(CommunicationResendService service) {
            InstituteStaffCheck staff = mock(InstituteStaffCheck.class);
            return new CommunicationResendController(service, staff);
        }

        @Bean
        AuditableAspect auditableAspect() {
            return new AuditableAspect();
        }

        @Bean
        AuditSpelEvaluator auditSpelEvaluator() {
            return new AuditSpelEvaluator();
        }

        @Bean
        PayloadRedactor payloadRedactor() {
            return new PayloadRedactor();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        AuditProperties auditProperties() {
            return new AuditProperties();
        }
    }
}
