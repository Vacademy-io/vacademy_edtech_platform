package vacademy.io.admin_core_service.features.notification_service.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteEmailOverrideService;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.service.InstituteService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.notification.entity.NotificationEventConfig;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The "Payment confirmation email" switch on Settings → Course
 * ({@code COURSE_SETTING.enrollmentNotifications.sendPaymentConfirmationEmail}).
 *
 * An institute whose own enrollment email already tells the buyer what they bought turns the
 * standard confirmation off, so a purchase arrives as one mail instead of two. Every institute
 * that never touched the switch must keep getting the confirmation exactly as before.
 */
class PaymentConfirmationSwitchTest {

    private static final String INSTITUTE_ID = "inst-1";

    private PaymentNotificatonService service;
    private InstituteSettingService settings;
    private NotificationService notificationService;
    private DynamicNotificationService dynamicNotificationService;
    private EnrollInviteEmailOverrideService inviteOverride;
    private Template template;

    @BeforeEach
    void setUp() throws IllegalAccessException {
        service = new PaymentNotificatonService();
        // Every collaborator a mock, so a new dependency on the send path cannot NPE this test.
        for (Field field : PaymentNotificatonService.class.getDeclaredFields()) {
            if (field.isAnnotationPresent(Autowired.class)) {
                field.setAccessible(true);
                field.set(service, mock(field.getType()));
            }
        }
        settings = (InstituteSettingService) ReflectionTestUtils.getField(service, "instituteSettingService");
        notificationService = (NotificationService) ReflectionTestUtils.getField(service, "notificationService");
        dynamicNotificationService = (DynamicNotificationService) ReflectionTestUtils.getField(service,
                "dynamicNotificationService");
        inviteOverride = (EnrollInviteEmailOverrideService) ReflectionTestUtils.getField(service,
                "enrollInviteEmailOverrideService");
        InstituteService instituteService = (InstituteService) ReflectionTestUtils.getField(service,
                "instituteService");

        Institute institute = new Institute();
        institute.setId(INSTITUTE_ID);
        institute.setInstituteName("Test Institute");
        when(instituteService.findById(INSTITUTE_ID)).thenReturn(institute);

        template = new Template();
        template.setInstituteId(INSTITUTE_ID);
        template.setType("EMAIL");
        template.setSubject("Payment received");
        template.setContent("<p>Thanks {{name}}</p>");
        NotificationEventConfig config = new NotificationEventConfig();
        when(dynamicNotificationService.findEventConfig(any(), eq(INSTITUTE_ID), any()))
                .thenReturn(Optional.of(config));
        when(dynamicNotificationService.resolveTemplate(config, INSTITUTE_ID)).thenReturn(template);
    }

    private void courseSetting(Object courseSettingData) {
        when(settings.getSettingByInstituteIdAndKey(INSTITUTE_ID, "COURSE_SETTING")).thenReturn(courseSettingData);
    }

    private static Map<String, Object> enrollmentNotifications(Map<String, Object> flags) {
        Map<String, Object> data = new HashMap<>();
        data.put("enrollmentNotifications", flags);
        return data;
    }

    private boolean send(PaymentLog paymentLog) {
        PaymentResponseDTO response = new PaymentResponseDTO();
        Map<String, Object> responseData = new HashMap<>();
        responseData.put("paymentStatus", "PAID");
        response.setResponseData(responseData);
        PaymentInitiationRequestDTO request = new PaymentInitiationRequestDTO();
        request.setCurrency("INR");
        UserDTO user = new UserDTO();
        user.setId("u-1");
        user.setEmail("buyer@example.com");
        return service.sendPaymentConfirmationNotification(INSTITUTE_ID, response, request, user,
                null, null, "eBook", paymentLog);
    }

    private static PaymentLog paymentLog(String enrollInviteId) {
        UserPlan plan = new UserPlan();
        plan.setEnrollInviteId(enrollInviteId);
        PaymentLog log = new PaymentLog();
        log.setId("pl-1");
        log.setPaymentAmount(25.0);
        log.setCurrency("INR");
        log.setUserPlan(plan);
        return log;
    }

    @Test
    @DisplayName("an institute that never touched the switch keeps the confirmation")
    void defaultsToOn() {
        courseSetting(null);
        assertTrue(service.isPaymentConfirmationEmailEnabled(INSTITUTE_ID));

        courseSetting(new HashMap<>());
        assertTrue(service.isPaymentConfirmationEmailEnabled(INSTITUTE_ID), "no enrollmentNotifications block");

        Map<String, Object> otherFlagsOnly = new HashMap<>();
        otherFlagsOnly.put("showSendCredentials", false);
        courseSetting(enrollmentNotifications(otherFlagsOnly));
        assertTrue(service.isPaymentConfirmationEmailEnabled(INSTITUTE_ID), "only the older flags saved");

        Map<String, Object> notABoolean = new HashMap<>();
        notABoolean.put(PaymentNotificatonService.SEND_PAYMENT_CONFIRMATION_FLAG, "false");
        courseSetting(enrollmentNotifications(notABoolean));
        assertTrue(service.isPaymentConfirmationEmailEnabled(INSTITUTE_ID), "only a real boolean false turns it off");

        assertTrue(service.isPaymentConfirmationEmailEnabled(null));
        assertTrue(service.isPaymentConfirmationEmailEnabled(" "));
    }

    @Test
    @DisplayName("a failed settings read keeps the confirmation")
    void readFailureKeepsIt() {
        when(settings.getSettingByInstituteIdAndKey(anyString(), anyString()))
                .thenThrow(new RuntimeException("db down"));
        assertTrue(service.isPaymentConfirmationEmailEnabled(INSTITUTE_ID));
    }

    @Test
    @DisplayName("switch off: no confirmation is built or sent")
    void switchedOff() {
        Map<String, Object> flags = new HashMap<>();
        flags.put(PaymentNotificatonService.SEND_PAYMENT_CONFIRMATION_FLAG, false);
        courseSetting(enrollmentNotifications(flags));
        assertFalse(service.isPaymentConfirmationEmailEnabled(INSTITUTE_ID));

        assertFalse(send(paymentLog(null)));

        verify(dynamicNotificationService, never()).findEventConfig(any(), anyString(), any());
        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("switch on: the confirmation goes as before")
    void switchedOn() {
        Map<String, Object> flags = new HashMap<>();
        flags.put(PaymentNotificatonService.SEND_PAYMENT_CONFIRMATION_FLAG, true);
        courseSetting(enrollmentNotifications(flags));

        assertTrue(send(paymentLog(null)));

        verify(notificationService).sendEmailViaUnified(any(), eq(INSTITUTE_ID));
    }

    @Test
    @DisplayName("switch off does not silence a CUSTOM_ONLY invite's own single email")
    void customOnlyInviteStillSends() {
        Map<String, Object> flags = new HashMap<>();
        flags.put(PaymentNotificatonService.SEND_PAYMENT_CONFIRMATION_FLAG, false);
        courseSetting(enrollmentNotifications(flags));
        Template inviteTemplate = new Template();
        inviteTemplate.setInstituteId(INSTITUTE_ID);
        inviteTemplate.setType("EMAIL");
        inviteTemplate.setSubject("Your pre-order");
        inviteTemplate.setContent("<p>Order confirmed</p>");
        when(inviteOverride.customOnlyTemplate("invite-1")).thenReturn(Optional.of(inviteTemplate));

        assertTrue(send(paymentLog("invite-1")));

        verify(notificationService).sendEmailViaUnified(any(), eq(INSTITUTE_ID));
        verify(dynamicNotificationService, never()).findEventConfig(any(), anyString(), any());
    }
}
