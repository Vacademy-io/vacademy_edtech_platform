package vacademy.io.admin_core_service.features.whatsapp_account_alert.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.whatsapp_account_alert.dto.WhatsAppAccountAlertRequest;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Tells every ADMIN of an institute that the WhatsApp provider is rejecting ALL messages of their
 * account (payment problem, restricted account, broken number registration) — the kind of failure
 * only the institute can fix, and which is otherwise invisible: the send API keeps answering
 * "sent", and users just never get their login OTP.
 *
 * <ul>
 *   <li><b>System alert</b> — the bell of every ADMIN.</li>
 *   <li><b>Email</b> — every ADMIN gets the "WhatsApp Account Problem - Admin Notification" template
 *       (DEFAULT row seeded by V858; an institute's own EMAIL template of that name wins). Email, not
 *       WhatsApp, because WhatsApp is the channel that is down.</li>
 * </ul>
 *
 * notification_service throttles the call to once per institute, error code and day.
 */
@Slf4j
@Service
public class WhatsAppAccountAlertService {

    static final String TEMPLATE_NAME = "WhatsApp Account Problem - Admin Notification";
    private static final String DEFAULT_INSTITUTE_ID = "DEFAULT";
    private static final String EMAIL_TYPE = "UTILITY_EMAIL";
    private static final String NEUTRAL_THEME_COLOR = "#333333";
    private static final String META_BUSINESS_URL = "https://business.facebook.com/";
    private static final ZoneId DISPLAY_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a 'IST'", Locale.ENGLISH);

    /** Plain-language description of one account-level failure, for people who are not technical. */
    record Problem(String title, String bellBody, String explanation, List<String> steps) {
    }

    private static final Map<String, Problem> PROBLEMS = Map.of(
            "131042", new Problem(
                    "WhatsApp messages are not being delivered: payment problem on your Meta account",
                    "Meta is rejecting every WhatsApp message from your number because of a payment problem on "
                            + "your Meta account. Login OTPs and all other WhatsApp messages are not reaching users. "
                            + "Update the payment method in WhatsApp Manager, Billing & payments.",
                    "Meta (WhatsApp) is rejecting every message sent from your WhatsApp Business number because "
                            + "there is a problem with the payment method on your Meta account. Until it is fixed, "
                            + "no WhatsApp message from your institute reaches anyone, including login OTPs, so "
                            + "users who log in with WhatsApp will not receive their code.",
                    List.of(
                            "Open Meta Business Suite (business.facebook.com) with an account that is an admin of "
                                    + "your WhatsApp Business account.",
                            "Go to WhatsApp Manager, then Billing &amp; payments (Payment settings).",
                            "Add a valid card, or update the card that failed or expired, and clear any unpaid balance.",
                            "Messages start getting delivered again a few minutes after the payment method is fixed.")),
            "131031", new Problem(
                    "WhatsApp messages are not being delivered: your WhatsApp account is restricted",
                    "Meta has restricted or locked your WhatsApp Business account, so every WhatsApp message, "
                            + "including login OTPs, is being rejected. Check Account quality in WhatsApp Manager.",
                    "Meta (WhatsApp) has restricted or locked your WhatsApp Business account, so every message "
                            + "sent from your number is rejected. Until it is resolved, no WhatsApp message from "
                            + "your institute reaches anyone, including login OTPs.",
                    List.of(
                            "Open Meta Business Suite (business.facebook.com) and go to WhatsApp Manager.",
                            "Open Account quality and read the reason Meta gives for the restriction.",
                            "Follow the steps Meta asks for, or request a review if you think it is a mistake.")),
            "131045", new Problem(
                    "WhatsApp messages are not being delivered: problem with your WhatsApp number",
                    "Meta is rejecting WhatsApp messages because your sending number is not properly registered. "
                            + "Login OTPs and all other WhatsApp messages are not reaching users. Check the number "
                            + "in WhatsApp Manager, Phone numbers.",
                    "Meta (WhatsApp) is rejecting every message because your WhatsApp Business phone number is not "
                            + "properly registered or its certificate is invalid. Until it is fixed, no WhatsApp "
                            + "message from your institute reaches anyone, including login OTPs.",
                    List.of(
                            "Open Meta Business Suite (business.facebook.com) and go to WhatsApp Manager.",
                            "Open Phone numbers and check the status of your sending number.",
                            "If it shows as pending, offline or not registered, complete the registration Meta asks for.")));

    private static final Problem GENERIC_PROBLEM = new Problem(
            "WhatsApp messages are not being delivered",
            "Meta is rejecting every WhatsApp message from your number because of a problem with your WhatsApp "
                    + "Business account. Login OTPs and all other WhatsApp messages are not reaching users.",
            "Meta (WhatsApp) is rejecting every message sent from your WhatsApp Business number because of a "
                    + "problem with your account. Until it is fixed, no WhatsApp message from your institute "
                    + "reaches anyone, including login OTPs.",
            List.of(
                    "Open Meta Business Suite (business.facebook.com) and go to WhatsApp Manager.",
                    "Check Account quality, Phone numbers and Billing &amp; payments for any warning, and fix it."));

    @Autowired
    private AuthService authService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private TemplateRepository templateRepository;

    @Autowired
    private InstituteRepository instituteRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Returns how many admins got the bell alert and how many emails went out. */
    public Map<String, Integer> notifyAdmins(WhatsAppAccountAlertRequest request) {
        Map<String, Integer> result = new LinkedHashMap<>();
        result.put("admins", 0);
        result.put("emails_sent", 0);
        if (request == null || isBlank(request.getInstituteId())) return result;
        String instituteId = request.getInstituteId();

        List<UserDTO> admins = authService.requireUsersByInstituteAndRoles(instituteId, List.of("ADMIN"));
        List<String> adminIds = admins.stream().map(UserDTO::getId).filter(id -> !isBlank(id)).distinct().toList();
        if (adminIds.isEmpty()) {
            log.warn("WhatsApp account alert: institute {} has no admins to tell", instituteId);
            return result;
        }
        result.put("admins", adminIds.size());

        Institute institute = instituteRepository.findById(instituteId).orElse(null);
        String instituteName = institute == null || institute.getInstituteName() == null ? "" : institute.getInstituteName();
        Problem problem = problemFor(request.getErrorCode());

        sendSystemAlert(instituteId, adminIds, instituteName, problem, request.getErrorCode());
        result.put("emails_sent", sendEmails(request, admins, institute, instituteName, problem));
        log.info("WhatsApp account alert ({}) for institute {}: {} admins, {} emails",
                request.getErrorCode(), instituteId, result.get("admins"), result.get("emails_sent"));
        return result;
    }

    static Problem problemFor(String errorCode) {
        return errorCode == null ? GENERIC_PROBLEM : PROBLEMS.getOrDefault(errorCode.trim(), GENERIC_PROBLEM);
    }

    /* ── bell ────────────────────────────────────────────────────────── */

    private void sendSystemAlert(String instituteId, List<String> adminIds, String instituteName,
                                 Problem problem, String errorCode) {
        try {
            Map<String, Object> settings = new HashMap<>();
            settings.put("priority", 3);
            settings.put("isDismissible", true);
            settings.put("showBadge", true);
            settings.put("isActive", true);
            notificationService.createSystemAlertAnnouncement(
                    instituteId, adminIds, problem.title(), problem.bellBody(), "system",
                    instituteName.isEmpty() ? "System" : instituteName, "ADMIN", settings,
                    "WHATSAPP_ACCOUNT", errorCode);
        } catch (Exception e) {
            log.warn("WhatsApp account alert: bell for institute {} failed: {}", instituteId, e.getMessage());
        }
    }

    /* ── email ───────────────────────────────────────────────────────── */

    private int sendEmails(WhatsAppAccountAlertRequest request, List<UserDTO> admins, Institute institute,
                           String instituteName, Problem problem) {
        String instituteId = request.getInstituteId();
        Optional<Template> template = templateRepository
                .findByInstituteIdAndNameAndType(instituteId, TEMPLATE_NAME, "EMAIL")
                .or(() -> templateRepository.findByInstituteIdAndNameAndType(DEFAULT_INSTITUTE_ID, TEMPLATE_NAME, "EMAIL"));
        if (template.isEmpty()) {
            log.warn("WhatsApp account alert: no '{}' email template; email skipped", TEMPLATE_NAME);
            return 0;
        }
        Map<String, String> values = placeholders(request, instituteName, themeColor(institute), problem);
        // Null lets the send path use the institute's own sender; never a platform address.
        String fromEmail = utilityFromEmail(institute).orElse(null);
        String fromName = instituteName.isEmpty() ? null : instituteName;
        int sent = 0;
        for (UserDTO admin : admins) {
            if (admin == null || isBlank(admin.getEmail())) continue;
            Map<String, String> perAdmin = new HashMap<>(values);
            perAdmin.put("recipient_name", esc(isBlank(admin.getFullName()) ? "there" : admin.getFullName()));
            try {
                notificationService.sendHtmlEmailViaUnified(admin.getEmail(),
                        apply(template.get().getSubject(), perAdmin), apply(template.get().getContent(), perAdmin),
                        instituteId, fromEmail, fromName, EMAIL_TYPE, "WHATSAPP_ACCOUNT_ALERT");
                sent++;
            } catch (Exception e) {
                log.warn("WhatsApp account alert: email to {} failed: {}", admin.getEmail(), e.getMessage());
            }
        }
        return sent;
    }

    /** Values are HTML-escaped except the steps list and explanation, which are built here. */
    static Map<String, String> placeholders(WhatsAppAccountAlertRequest r, String instituteName, String themeColor,
                                            Problem problem) {
        Map<String, String> v = new HashMap<>();
        v.put("institute_name", esc(instituteName));
        v.put("institute_theme_color", esc(themeColor));
        v.put("problem_title", esc(problem.title()));
        v.put("problem_explanation", esc(problem.explanation()));
        StringBuilder steps = new StringBuilder("<ol style=\"margin:0;padding-left:20px;\">");
        // Steps are fixed text above; "&amp;" in them is already an entity.
        problem.steps().forEach(step -> steps.append("<li style=\"margin:0 0 6px;\">").append(step).append("</li>"));
        steps.append("</ol>");
        v.put("fix_steps_html", steps.toString());
        v.put("whatsapp_number", esc(formatNumber(r.getBusinessPhoneNumber())));
        v.put("failed_at", esc(formatTime(r.getFailedAt())));
        v.put("error_code", esc(nz(r.getErrorCode())));
        v.put("error_message", esc(nz(r.getErrorMessage())));
        v.put("meta_business_url", META_BUSINESS_URL);
        return v;
    }

    static String formatNumber(String digits) {
        if (isBlank(digits)) return "your WhatsApp Business number";
        String d = digits.trim();
        return d.startsWith("+") ? d : "+" + d;
    }

    static String formatTime(String isoInstant) {
        try {
            return DISPLAY_TIME.format(Instant.parse(isoInstant).atZone(DISPLAY_ZONE));
        } catch (Exception e) {
            return DISPLAY_TIME.format(Instant.now().atZone(DISPLAY_ZONE));
        }
    }

    private String themeColor(Institute institute) {
        String t = institute == null ? null : institute.getInstituteThemeCode();
        if (isBlank(t)) return NEUTRAL_THEME_COLOR;
        t = t.trim();
        return t.matches("^[0-9A-Fa-f]{6}$") ? "#" + t : t;
    }

    /** institute.setting → EMAIL_SETTING.data.UTILITY_EMAIL.from, address part only. */
    private Optional<String> utilityFromEmail(Institute institute) {
        if (institute == null || isBlank(institute.getSetting())) return Optional.empty();
        try {
            JsonNode from = objectMapper.readTree(institute.getSetting()).path("setting").path("EMAIL_SETTING")
                    .path("data").path("UTILITY_EMAIL").path("from");
            if (!from.isTextual() || from.asText().isBlank()) return Optional.empty();
            String raw = from.asText().trim();
            int lt = raw.indexOf('<');
            int gt = raw.indexOf('>');
            return Optional.of(lt >= 0 && gt > lt + 1 ? raw.substring(lt + 1, gt).trim() : raw);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    static String apply(String template, Map<String, String> values) {
        if (template == null) return "";
        String out = template;
        for (Map.Entry<String, String> e : values.entrySet()) {
            out = out.replace("{{" + e.getKey() + "}}", e.getValue() == null ? "" : e.getValue());
        }
        return out;
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
