package vacademy.io.auth_service.feature.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.notification.constants.NotificationConstant;
import vacademy.io.auth_service.feature.notification.dto.NotificationDTO;
import vacademy.io.auth_service.feature.auth.dto.NotificationTemplateConfigDTO;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPRequest;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.notification.dto.unified.UnifiedSendRequest;
import vacademy.io.auth_service.feature.notification.dto.unified.UnifiedSendResponse;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.common.notification.dto.GenericEmailRequest;

import java.util.List;

@Service
public class NotificationService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(NotificationService.class);


    @Autowired
    private InternalClientUtils internalClientUtils;

    @Value("${spring.application.name}")
    private String clientName;

    @Value("${notification.server.baseurl}")
    private String notificationServerBaseUrl;

    @Value("${admin.core.service.base_url}")
    private String adminCoreServiceBaseUrl;

    public NotificationTemplateConfigDTO getTemplateConfig(
            String eventName, String instituteId, String templateType) {

        String url = "/admin-core-service/internal/v1/notification-config/by-event" +
                "?event_name=" + eventName +
                "&institute_id=" + instituteId +
                "&template_type=" + templateType;

        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                clientName,
                HttpMethod.GET.name(),
                adminCoreServiceBaseUrl,
                url,
                null);

        ObjectMapper objectMapper = new ObjectMapper();
        try {
            return objectMapper.readValue(response.getBody(),
                    new TypeReference<NotificationTemplateConfigDTO>() {
                    });
        } catch (JsonProcessingException e) {
            throw new VacademyException("Failed to parse template config: " + e.getMessage());
        }
    }

    public String sendOtp(EmailOTPRequest emailOTPRequest, String instituteId) {
        // Removed the redundant 'clientName' parameter, we can use the injected
        // clientName field here
        instituteId = instituteId != null ? instituteId : "";
        String url = NotificationConstant.SEND_EMAIL_OTP + "?instituteId=" + instituteId;
        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                clientName, // Directly use the injected 'clientName'
                HttpMethod.POST.name(),
                notificationServerBaseUrl,
                url,
                emailOTPRequest);
        return response.getBody();
    }

    public Boolean verifyOTP(EmailOTPRequest request) {

        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName, HttpMethod.POST.name(),
                notificationServerBaseUrl, NotificationConstant.VERIFY_EMAIL_OTP, request);

        ObjectMapper objectMapper = new ObjectMapper();
        try {
            Boolean isOtpValid = objectMapper.readValue(response.getBody(), new TypeReference<Boolean>() {
            });

            return isOtpValid;
        } catch (JsonProcessingException e) {
            throw new VacademyException(e.getMessage());
        }
    }

    // Old methods (sendGenericHtmlMail, sendEmailToUsers) removed — replaced by bridge methods below

    public String sendWhatsAppOtp(WhatsAppOTPRequest whatsAppOTPRequest) {
        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                clientName,
                HttpMethod.POST.name(),
                notificationServerBaseUrl,
                NotificationConstant.SEND_WHATSAPP_OTP,
                whatsAppOTPRequest);
        return response.getBody();
    }

    /**
     * Send a WhatsApp OTP using the platform-default Meta credentials configured
     * on notification_service. Used for pre-signup flows that have no institute
     * scope yet (e.g. Vimotion onboarding).
     */
    public String sendPlatformDefaultWhatsAppOtp(String phoneNumber) {
        WhatsAppOTPRequest body = WhatsAppOTPRequest.builder()
                .phoneNumber(phoneNumber)
                .build();
        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                clientName,
                HttpMethod.POST.name(),
                notificationServerBaseUrl,
                NotificationConstant.SEND_PLATFORM_DEFAULT_WHATSAPP_OTP,
                body);
        return response.getBody();
    }

    public Boolean verifyWhatsAppOTP(WhatsAppOTPVerifyRequest request) {
        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                clientName,
                HttpMethod.POST.name(),
                notificationServerBaseUrl,
                NotificationConstant.VERIFY_WHATSAPP_OTP,
                request);

        ObjectMapper objectMapper = new ObjectMapper();
        try {
            Boolean isOtpValid = objectMapper.readValue(response.getBody(), new TypeReference<Boolean>() {
            });
            return isOtpValid;
        } catch (JsonProcessingException e) {
            throw new VacademyException(e.getMessage());
        }
    }

    /**
     * Uses up the code a sign-in was checked with (sent with {@code forLogin}); call it just before
     * handing out tokens. True when the code has already signed someone in, so this sign-in must stop.
     * When notification-service cannot say, the sign-in goes on: the code itself was checked a moment ago.
     */
    public boolean emailOtpAlreadyUsed(String email, String otp) {
        return otpAlreadyUsed(NotificationConstant.USE_EMAIL_OTP,
                EmailOTPRequest.builder().to(email).otp(otp).build());
    }

    /** As {@link #emailOtpAlreadyUsed}, for a WhatsApp code. */
    public boolean whatsAppOtpAlreadyUsed(String phoneNumber, String otp) {
        return otpAlreadyUsed(NotificationConstant.USE_WHATSAPP_OTP,
                WhatsAppOTPVerifyRequest.builder().phoneNumber(phoneNumber).otp(otp).build());
    }

    private boolean otpAlreadyUsed(String route, Object request) {
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(clientName,
                    HttpMethod.POST.name(), notificationServerBaseUrl, route, request);
            return response != null && "false".equals(response.getBody() == null ? null : response.getBody().trim());
        } catch (RuntimeException e) {
            log.warn("OTP_USE_NOT_RECORDED route={} error={}", route, e.getClass().getSimpleName());
            return false;
        }
    }

    // ==================== Unified Send Bridge ====================

    /**
     * Every email auth-service sends is account access (login details, password reset, invites,
     * sign-up), which email billing never charges or holds back.
     */
    static final String BILLING_CLASS_ACCOUNT = "FREE";

    public UnifiedSendResponse sendUnified(UnifiedSendRequest request) {
        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                clientName, HttpMethod.POST.name(),
                notificationServerBaseUrl,
                NotificationConstant.UNIFIED_SEND,
                request);

        ObjectMapper mapper = new ObjectMapper();
        mapper.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        try {
            return mapper.readValue(response.getBody(), UnifiedSendResponse.class);
        } catch (JsonProcessingException e) {
            throw new VacademyException("Error parsing unified send response: " + e.getMessage());
        }
    }

    /**
     * Bridge: GenericEmailRequest → unified send.
     * Returns UnifiedSendResponse but callers that check Boolean can use isSuccess().
     */
    public UnifiedSendResponse sendGenericHtmlMailViaUnified(GenericEmailRequest request, String instituteId) {
        return sendGenericHtmlMailViaUnified(request, instituteId, false);
    }

    /** @param confidential true for a staff member's login details: the log keeps no text */
    public UnifiedSendResponse sendGenericHtmlMailViaUnified(GenericEmailRequest request, String instituteId,
            boolean confidential) {
        String emailType = request.getEmailType() != null ? request.getEmailType() : "UTILITY_EMAIL";

        // A caller that names its event (GenericEmailRequest.service) gets that name as the send
        // source, which is what notification-service's EmailCcResolver matches institute-configured
        // CC/BCC copies on. Callers that leave it blank keep the previous generic "auth-service"
        // source and so remain uncopyable — that is intentional, not an oversight: an email must be
        // explicitly named before an admin can select it as a copy trigger.
        String source = StringUtils.hasText(request.getService()) ? request.getService() : "auth-service";

        return sendUnified(UnifiedSendRequest.builder()
                .instituteId(instituteId != null ? instituteId : "")
                .channel("EMAIL")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder()
                        .email(request.getTo()).build()))
                .options(UnifiedSendRequest.SendOptions.builder()
                        .emailSubject(request.getSubject())
                        .billingClass(BILLING_CLASS_ACCOUNT)
                        .emailBody(request.getBody())
                        .emailType(emailType)
                        .confidential(confidential ? true : null)
                        .source(source)
                        .build())
                .build());
    }

    /** The same send under a product's own address, for the mail its self sign-up triggers. */
    public UnifiedSendResponse sendGenericHtmlMailAs(GenericEmailRequest request, String instituteId,
            String fromEmail, String fromName, boolean confidential) {
        return sendUnified(UnifiedSendRequest.builder()
                .instituteId(instituteId != null ? instituteId : "")
                .channel("EMAIL")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder()
                        .email(request.getTo()).build()))
                .options(UnifiedSendRequest.SendOptions.builder()
                        .emailSubject(request.getSubject())
                        .billingClass(BILLING_CLASS_ACCOUNT)
                        .emailBody(request.getBody())
                        .emailType("UTILITY_EMAIL")
                        .fromEmail(fromEmail)
                        .fromName(fromName)
                        .confidential(confidential ? true : null)
                        .source("auth-service")
                        .build())
                .build());
    }

    /**
     * Bridge: GenericEmailRequest → unified send, returns Boolean for callers that check result.
     */
    public Boolean sendGenericHtmlMailViaUnifiedAsBoolean(GenericEmailRequest request, String instituteId) {
        return sendGenericHtmlMailViaUnifiedAsBoolean(request, instituteId, false);
    }

    /** @param confidential true for a staff member's login details: the log keeps no text */
    public Boolean sendGenericHtmlMailViaUnifiedAsBoolean(GenericEmailRequest request, String instituteId,
            boolean confidential) {
        try {
            UnifiedSendResponse response = sendGenericHtmlMailViaUnified(request, instituteId, confidential);
            return response != null && response.getAccepted() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Bridge: NotificationDTO → unified send.
     *
     * @param confidential true when it carries a staff member's login details: the log keeps no text
     */
    public UnifiedSendResponse sendEmailViaUnified(NotificationDTO dto, String instituteId, boolean confidential) {
        java.util.List<UnifiedSendRequest.Recipient> recipients = new java.util.ArrayList<>();
        if (dto.getUsers() != null) {
            for (var user : dto.getUsers()) {
                recipients.add(UnifiedSendRequest.Recipient.builder()
                        .email(user.getChannelId())
                        .userId(user.getUserId())
                        .variables(user.getPlaceholders())
                        .build());
            }
        }

        return sendUnified(UnifiedSendRequest.builder()
                .instituteId(instituteId != null ? instituteId : "")
                .channel("EMAIL")
                .recipients(recipients)
                .options(UnifiedSendRequest.SendOptions.builder()
                        .emailSubject(dto.getSubject())
                        .billingClass(BILLING_CLASS_ACCOUNT)
                        .emailBody(dto.getBody())
                        .emailType("UTILITY_EMAIL")
                        .confidential(confidential ? true : null)
                        .source(dto.getSource())
                        .sourceId(dto.getSourceId())
                        .build())
                .build());
    }
}
