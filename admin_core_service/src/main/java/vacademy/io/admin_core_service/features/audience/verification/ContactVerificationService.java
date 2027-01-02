package vacademy.io.admin_core_service.features.audience.verification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientResponseException;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.PublicLeadRateLimiter;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.Channel;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.Entry;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.SendRequest;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.SendResponse;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.VerifyRequest;
import vacademy.io.admin_core_service.features.audience.verification.ContactVerificationDTOs.VerifyResponse;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification.dto.NotificationTemplateConfigDTO;
import vacademy.io.admin_core_service.features.notification.service.NotificationConfigService;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Sends and checks the one-time codes a lead list asks for on its Email and Phone fields.
 *
 * Everything that decides HOW a code is sent (sender, template, WhatsApp account) is read
 * from the list's own saved setting, never from the request, so a public caller can only
 * ask for "a code for this list on this value".
 *
 * Phone codes go from the institute's linked WhatsApp when it has a working WATI or Meta
 * connection (and a template to use), and from Vacademy's WhatsApp otherwise. Email codes
 * go from the chosen sender, in the chosen template when it carries {{otp}}, else in the
 * standard OTP email.
 *
 * Verification is a gate in the form screens; it issues no token. Bulk upload and API
 * leads are never asked for a code, by design, and they share the public submit endpoint.
 */
@Service
@Slf4j
public class ContactVerificationService {

    private static final String SEND_CUSTOM_EMAIL_OTP = "/notification-service/internal/v1/send-custom-email-otp";
    private static final String VERIFY_EMAIL_OTP = "/notification-service/internal/v1/verify-email-otp";
    private static final String SEND_WHATSAPP_OTP = "/notification-service/internal/v1/send-whatsapp-otp";
    private static final String SEND_VACADEMY_WHATSAPP_OTP =
            "/notification-service/internal/v1/send-platform-default-whatsapp-otp";
    private static final String VERIFY_WHATSAPP_OTP = "/notification-service/internal/v1/verify-whatsapp-otp";
    private static final String OTP_SERVICE = "lead-verification";

    /** Its own window, so asking for codes never uses up the lead-submit allowance. */
    private final PublicLeadRateLimiter sendLimiter = new PublicLeadRateLimiter();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private AudienceRepository audienceRepository;

    @Autowired
    private InstituteRepository instituteRepository;

    @Autowired
    private TemplateRepository templateRepository;

    @Autowired
    private NotificationConfigService notificationConfigService;

    @Autowired
    private InternalClientUtils internalClientUtils;

    @Value("${spring.application.name}")
    private String applicationName;

    @Value("${notification.server.baseurl}")
    private String notificationServerBaseUrl;

    /** Institute whose linked WhatsApp is "Vacademy's WhatsApp" (Vacademy Admin on prod). */
    @Value("${contact.verification.vacademy-whatsapp.institute-id:ca3c4734-7913-48a8-b116-f8f7e0c60eba}")
    private String vacademyWhatsAppInstituteId;

    /**
     * Its approved AUTHENTICATION template on Meta: {{1}} in the body, and a copy-code
     * button. Created 2026-12-09 (Meta id 1106342365752061). Our notification_template
     * table still lists an otp_ll that no longer exists on Meta, so check Meta, not that
     * table, before changing this.
     */
    @Value("${contact.verification.vacademy-whatsapp.template-name:vacademy_lead_otp}")
    private String vacademyWhatsAppTemplate;

    @Value("${contact.verification.vacademy-whatsapp.language-code:en}")
    private String vacademyWhatsAppLanguage;

    public SendResponse send(SendRequest request, String clientIp) {
        Audience audience = requireAudience(request.getInstituteId(), request.getAudienceId());
        Channel channel = requireChannel(request.getChannel());
        String value = normalize(channel, request.getValue());
        if (!StringUtils.hasText(value)) {
            throw new VacademyException(channel == Channel.EMAIL
                    ? "Enter an email address first" : "Enter a phone number first");
        }
        if (!sendLimiter.tryAcquire(clientIp, audience.getInstituteId())) {
            throw new VacademyException("Too many codes requested. Please wait a few minutes and try again.");
        }

        ContactVerificationSettings settings = ContactVerificationSettings.parse(audience.getSettingJson());
        Entry entry = request.getEntry() == null ? Entry.FORM : request.getEntry();

        if (channel == Channel.EMAIL) {
            ContactVerificationSettings.Email email = settings.getEmail();
            requireTurnedOn(email.isEnabled(), entry == Entry.STAFF ? email.isOnStaffEntry() : email.isOnForm());
            // The name comes from a public form: kept short; notification_service escapes it.
            String name = request.getName() == null ? null : request.getName().trim();
            if (name != null && name.length() > 80) {
                name = name.substring(0, 80);
            }
            return sendEmail(audience, email, value, name);
        }
        ContactVerificationSettings.Phone phone = settings.getPhone();
        requireTurnedOn(phone.isEnabled(), entry == Entry.STAFF ? phone.isOnStaffEntry() : phone.isOnForm());
        return sendPhone(audience, phone, value);
    }

    public VerifyResponse verify(VerifyRequest request) {
        Audience audience = requireAudience(request.getInstituteId(), request.getAudienceId());
        Channel channel = requireChannel(request.getChannel());
        String value = normalize(channel, request.getValue());
        String otp = request.getOtp() == null ? "" : request.getOtp().trim();
        if (!StringUtils.hasText(value) || !StringUtils.hasText(otp)) {
            return VerifyResponse.builder().verified(false).message("Enter the code you received").build();
        }
        ContactVerificationSettings settings = ContactVerificationSettings.parse(audience.getSettingJson());
        boolean turnedOn = channel == Channel.EMAIL ? settings.getEmail().isActive() : settings.getPhone().isActive();
        if (!turnedOn) {
            throw new VacademyException("Verification is not turned on for this list");
        }

        Object body;
        String route;
        if (channel == Channel.EMAIL) {
            body = EmailOTPRequest.builder().to(value).otp(otp).build();
            route = VERIFY_EMAIL_OTP;
        } else {
            Map<String, Object> phoneBody = new LinkedHashMap<>();
            phoneBody.put("phone_number", value);
            phoneBody.put("otp", otp);
            body = phoneBody;
            route = VERIFY_WHATSAPP_OTP;
        }
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                    applicationName, HttpMethod.POST.name(), notificationServerBaseUrl, route, body);
            boolean verified = response != null && Boolean.parseBoolean(response.getBody());
            return VerifyResponse.builder()
                    .verified(verified)
                    .message(verified ? "Verified" : "That code is not right. Please check and try again.")
                    .build();
        } catch (RestClientResponseException e) {
            // notification_service answers an expired code with an error status.
            String text = e.getResponseBodyAsString();
            boolean expired = text != null && text.toLowerCase().contains("expired");
            return VerifyResponse.builder()
                    .verified(false)
                    .message(expired ? "This code has expired. Please ask for a new one."
                            : "That code is not right. Please check and try again.")
                    .build();
        } catch (Exception e) {
            // Timeout / connection refused: not the lead's fault, and not a wrong code.
            log.error("Verification check for list {} failed: {}", audience.getId(), e.getMessage());
            throw new VacademyException("Couldn't check the code right now. Please try again.");
        }
    }

    // ── Email ────────────────────────────────────────────────────────────

    private SendResponse sendEmail(Audience audience, ContactVerificationSettings.Email email, String to,
            String name) {
        String subject = null;
        String htmlBody = null;
        if (StringUtils.hasText(email.getTemplateId())) {
            Optional<Template> template = templateRepository.findById(email.getTemplateId());
            if (template.isPresent() && audience.getInstituteId().equals(template.get().getInstituteId())) {
                subject = template.get().getSubject();
                htmlBody = template.get().getContent();
            } else {
                // A deleted or foreign template must not stop the lead: the standard email goes.
                log.warn("Verification email template {} not usable for list {}; sending the standard one",
                        email.getTemplateId(), audience.getId());
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("to", to);
        body.put("institute_id", audience.getInstituteId());
        body.put("email_type", email.getEmailType());
        body.put("subject", subject);
        body.put("html_body", htmlBody);
        body.put("name", name);
        body.put("service", OTP_SERVICE);

        boolean sent;
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                    applicationName, HttpMethod.POST.name(), notificationServerBaseUrl, SEND_CUSTOM_EMAIL_OTP,
                    body);
            sent = response != null && Boolean.parseBoolean(response.getBody());
        } catch (Exception e) {
            log.error("Verification email for list {} failed: {}", audience.getId(), e.getMessage());
            throw new VacademyException("Couldn't send the code. Please try again.");
        }
        if (!sent) {
            throw new VacademyException(
                    "Couldn't send the code. If you asked several times, wait a few minutes and try again.");
        }
        return SendResponse.builder().sent(true).message("Code sent to " + to).build();
    }

    // ── Phone (WhatsApp) ─────────────────────────────────────────────────

    /**
     * An institute with its own WhatsApp always sends from it: Vacademy's account is only
     * for institutes with none linked (a list saved earlier with sender VACADEMY included).
     * With more than one account linked, the one picked on the list is used; otherwise the
     * institute's active one.
     */
    private SendResponse sendPhone(Audience audience, ContactVerificationSettings.Phone phone, String number) {
        String instituteId = audience.getInstituteId();
        List<String> linked = linkedWhatsAppProviders(instituteId);
        boolean activeUsable = hasUsableInstituteWhatsApp(instituteId);
        if (activeUsable || !linked.isEmpty()) {
            String picked = phone.getProvider() == null ? "" : phone.getProvider().toUpperCase();
            String provider = linked.contains(picked) ? picked : activeUsable ? null : linked.get(0);
            Map<String, Object> request = instituteOtpRequest(instituteId, phone, number);
            if (request != null) {
                if (provider != null) {
                    request.put("provider", provider);
                }
                postWhatsApp(SEND_WHATSAPP_OTP, request);
                return SendResponse.builder().sent(true).sentFrom("INSTITUTE")
                        .message("Code sent on WhatsApp to " + number).build();
            }
            log.info("Institute {} has WhatsApp but no OTP template; sending list {} code from Vacademy",
                    audience.getInstituteId(), audience.getId());
        }
        sendFromVacademy(number);
        return SendResponse.builder().sent(true).sentFrom("VACADEMY")
                .message("Code sent on WhatsApp to " + number).build();
    }

    /**
     * "Vacademy's WhatsApp" is the account linked on the Vacademy Admin institute, sent
     * with its approved authentication template. The platform-default credentials belong
     * to a differently named business number, so they are only the last resort: when that
     * institute has no WhatsApp linked (another environment), or Meta refuses the send
     * (template removed, number blocked). A lead must never be left without a code.
     */
    private void sendFromVacademy(String number) {
        if (StringUtils.hasText(vacademyWhatsAppInstituteId)
                && hasUsableInstituteWhatsApp(vacademyWhatsAppInstituteId)) {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("phone_number", number);
            request.put("institute_id", vacademyWhatsAppInstituteId);
            request.put("template_name", vacademyWhatsAppTemplate);
            request.put("language_code", vacademyWhatsAppLanguage);
            request.put("setting_json", templateParameters(1, true, vacademyWhatsAppLanguage));
            try {
                postWhatsApp(SEND_WHATSAPP_OTP, request);
                return;
            } catch (VacademyException e) {
                log.error("Vacademy WhatsApp send with template {} failed; falling back to the platform-default sender",
                        vacademyWhatsAppTemplate);
            }
        } else {
            log.warn("Vacademy WhatsApp institute {} has no usable WhatsApp; using the platform-default sender",
                    vacademyWhatsAppInstituteId);
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("phone_number", number);
        postWhatsApp(SEND_VACADEMY_WHATSAPP_OTP, request);
    }

    /**
     * The OTP request for the institute's own account, or null when no template can be
     * named (none picked on the list and no OTP_REQUEST config on the institute).
     */
    private Map<String, Object> instituteOtpRequest(String instituteId, ContactVerificationSettings.Phone phone,
            String number) {
        String templateName;
        String languageCode;
        String settingJson;
        if (StringUtils.hasText(phone.getTemplateName())) {
            templateName = phone.getTemplateName();
            languageCode = StringUtils.hasText(phone.getLanguageCode()) ? phone.getLanguageCode() : "en";
            settingJson = templateParameters(phone.getBodyVariableCount(), phone.isHasCodeButton(), languageCode);
        } else {
            NotificationTemplateConfigDTO config;
            try {
                config = notificationConfigService.getTemplateConfigByEvent("OTP_REQUEST", instituteId, "WHATSAPP");
            } catch (Exception e) {
                return null;
            }
            if (config == null || !StringUtils.hasText(config.getTemplateName())) {
                return null;
            }
            templateName = config.getTemplateName();
            languageCode = config.getLanguageCode();
            settingJson = config.getSettingJson();
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("phone_number", number);
        request.put("institute_id", instituteId);
        request.put("template_name", templateName);
        request.put("language_code", languageCode);
        request.put("setting_json", settingJson);
        return request;
    }

    /** Parameter shape the Meta provider reads: every placeholder is filled with the code. */
    String templateParameters(int bodyVariableCount, boolean hasCodeButton, String languageCode) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("language_code", languageCode);
        ObjectNode parameters = root.putObject("parameters");
        ArrayNode bodyParams = parameters.putArray("body");
        for (int i = 0; i < Math.max(1, bodyVariableCount); i++) {
            bodyParams.addObject().put("source", "otp").put("type", "text");
        }
        if (hasCodeButton) {
            parameters.putArray("button").addObject().put("source", "otp").put("type", "text");
        }
        return root.toString();
    }

    private void postWhatsApp(String route, Map<String, Object> body) {
        String responseBody;
        try {
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                    applicationName, HttpMethod.POST.name(), notificationServerBaseUrl, route, body);
            responseBody = response == null ? null : response.getBody();
        } catch (Exception e) {
            log.error("WhatsApp verification code not sent: {}", e.getMessage());
            throw new VacademyException("Couldn't send the code on WhatsApp. Check the number and try again.");
        }
        // A provider refusal comes back as 200 with success=false.
        if (StringUtils.hasText(responseBody)) {
            try {
                JsonNode node = objectMapper.readTree(responseBody);
                if (node.has("success") && !node.path("success").asBoolean(true)) {
                    log.error("WhatsApp verification code refused: {}", node.path("message").asText(""));
                    throw new VacademyException(
                            "Couldn't send the code on WhatsApp. Check the number and try again.");
                }
            } catch (VacademyException e) {
                throw e;
            } catch (Exception ignored) {
                // Unreadable body is not proof of failure.
            }
        }
    }

    /**
     * Every WhatsApp account the institute has linked that can send a code (META, WATI),
     * whether or not it is the active one. Same credential keys as notification_service's
     * WhatsAppProviderFactory.
     */
    List<String> linkedWhatsAppProviders(String instituteId) {
        List<String> linked = new ArrayList<>();
        Optional<Institute> institute = instituteRepository.findById(instituteId);
        if (institute.isEmpty() || !StringUtils.hasText(institute.get().getSetting())) {
            return linked;
        }
        try {
            JsonNode root = objectMapper.readTree(institute.get().getSetting());
            JsonNode settings = root.has("setting") ? root.get("setting") : root;
            JsonNode data = settings.path("WHATSAPP_SETTING").path("data");
            JsonNode utility = data.path("UTILITY_WHATSAPP");
            JsonNode utilityMeta = data.path("UTILITY_META_WHATSAPP");

            JsonNode metaSource = "META".equalsIgnoreCase(utilityMeta.path("provider").asText(""))
                    ? utilityMeta : utility;
            JsonNode meta = metaSource.has("meta") ? metaSource.get("meta") : metaSource;
            String token = meta.path("accessToken").asText(meta.path("access_token").asText(""));
            String phoneId = meta.path("appId").asText(
                    meta.path("phone_number_id").asText(meta.path("phoneNumberId").asText("")));
            if (StringUtils.hasText(token) && StringUtils.hasText(phoneId)) {
                linked.add("META");
            }
            JsonNode wati = utility.path("wati");
            if (StringUtils.hasText(wati.path("apiKey").asText(wati.path("api_key").asText("")))) {
                linked.add("WATI");
            }
        } catch (Exception e) {
            log.warn("Could not read WhatsApp settings of institute {}: {}", instituteId, e.getMessage());
        }
        return linked;
    }

    /**
     * Mirrors notification_service's WhatsAppProviderFactory: true when the account it
     * would pick has the credentials it needs.
     */
    boolean hasUsableInstituteWhatsApp(String instituteId) {
        Optional<Institute> institute = instituteRepository.findById(instituteId);
        if (institute.isEmpty() || !StringUtils.hasText(institute.get().getSetting())) {
            return false;
        }
        try {
            JsonNode root = objectMapper.readTree(institute.get().getSetting());
            JsonNode settings = root.has("setting") ? root.get("setting") : root;
            JsonNode data = settings.path("WHATSAPP_SETTING").path("data");
            JsonNode utility = data.path("UTILITY_WHATSAPP");
            JsonNode utilityMeta = data.path("UTILITY_META_WHATSAPP");

            if ("WATI".equalsIgnoreCase(utility.path("provider").asText(""))) {
                JsonNode wati = utility.has("wati") ? utility.get("wati") : utility;
                return StringUtils.hasText(wati.path("apiKey").asText(wati.path("api_key").asText("")));
            }
            JsonNode metaSource = "META".equalsIgnoreCase(utilityMeta.path("provider").asText(""))
                    ? utilityMeta : utility;
            JsonNode meta = metaSource.has("meta") ? metaSource.get("meta") : metaSource;
            String token = meta.path("accessToken").asText(meta.path("access_token").asText(""));
            String phoneId = meta.path("appId").asText(
                    meta.path("phone_number_id").asText(meta.path("phoneNumberId").asText("")));
            return StringUtils.hasText(token) && StringUtils.hasText(phoneId);
        } catch (Exception e) {
            return false;
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private Audience requireAudience(String instituteId, String audienceId) {
        if (!StringUtils.hasText(audienceId)) {
            throw new VacademyException("Lead list is required");
        }
        Audience audience = audienceRepository.findById(audienceId)
                .orElseThrow(() -> new VacademyException("Lead list not found"));
        if (StringUtils.hasText(instituteId) && !instituteId.equals(audience.getInstituteId())) {
            throw new VacademyException("Lead list not found");
        }
        return audience;
    }

    private static Channel requireChannel(Channel channel) {
        if (channel == null) {
            throw new VacademyException("Channel is required");
        }
        return channel;
    }

    private static void requireTurnedOn(boolean enabled, boolean forThisEntry) {
        if (!enabled || !forThisEntry) {
            throw new VacademyException("Verification is not turned on for this list");
        }
    }

    /** Same normalisation on send and verify, since codes are looked up by this value. */
    static String normalize(Channel channel, String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (channel == Channel.EMAIL) {
            return trimmed.toLowerCase();
        }
        return trimmed.replaceAll("[\\s()\\-]", "");
    }
}
