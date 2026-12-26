package vacademy.io.admin_core_service.features.whatsapp_account_alert.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.whatsapp_account_alert.dto.WhatsAppAccountAlertRequest;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Tells an institute's chosen people that the WhatsApp provider is rejecting ALL messages of
 * their account (payment problem, restricted account, number registration). Only the institute
 * can fix these, and they are otherwise invisible: the send API keeps answering "sent" and users
 * simply never get their login OTP.
 *
 * <p><b>Who</b> comes from {@link WhatsAppAccountAlertSetting} (Settings, WhatsApp): roles,
 * specific team members and extra email addresses; every ADMIN when the institute never set it,
 * nobody when it is switched off. Team members get a bell alert and an email; extra addresses
 * get the email.
 *
 * <p><b>What</b> comes from templates, so no wording lives here. Each error code maps to a
 * template name; an institute's own EMAIL template of that name wins over the DEFAULT row seeded
 * by V858, and an unknown code uses the general template. The bell title is the rendered subject,
 * the bell text the element with {@code id="summary"} in the rendered body.
 *
 * <p>notification_service throttles the call to once per institute, error code and day.
 */
@Slf4j
@Service
public class WhatsAppAccountAlertService {

    static final String GENERAL_TEMPLATE = "WhatsApp Account Problem - Admin Notification";
    static final Map<String, String> TEMPLATE_BY_CODE = Map.of(
            "131042", "WhatsApp Account Problem - Payment - Admin Notification",
            "131031", "WhatsApp Account Problem - Account Restricted - Admin Notification",
            "131045", "WhatsApp Account Problem - Phone Number - Admin Notification");

    private static final String DEFAULT_INSTITUTE_ID = "DEFAULT";
    private static final String EMAIL_TYPE = "UTILITY_EMAIL";
    private static final String STUDENT_ROLE = "STUDENT";
    private static final String NEUTRAL_THEME_COLOR = "#333333";
    private static final int BELL_TEXT_CHARS = 400;
    private static final DateTimeFormatter DISPLAY_TIME =
            DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a z", Locale.ENGLISH);

    @Autowired
    private AuthService authService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private TemplateRepository templateRepository;

    @Autowired
    private InstituteRepository instituteRepository;

    @Autowired
    private InstituteTimezoneService instituteTimezoneService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Returns how many people got the bell alert and how many emails went out. */
    public Map<String, Integer> notifyAdmins(WhatsAppAccountAlertRequest request) {
        Map<String, Integer> result = new LinkedHashMap<>();
        result.put("bell_recipients", 0);
        result.put("emails_sent", 0);
        if (request == null || isBlank(request.getInstituteId())) return result;
        String instituteId = request.getInstituteId();

        Institute institute = instituteRepository.findById(instituteId).orElse(null);
        WhatsAppAccountAlertSetting setting = setting(institute);
        if (!setting.enabled()) {
            log.info("WhatsApp account alert ({}) for institute {}: switched off by the institute",
                    request.getErrorCode(), instituteId);
            return result;
        }

        Optional<Template> template = template(instituteId, request.getErrorCode());
        if (template.isEmpty()) {
            log.warn("WhatsApp account alert: no template for code {}; nothing sent", request.getErrorCode());
            return result;
        }

        List<UserDTO> users = recipients(instituteId, setting);
        String instituteName = institute == null || institute.getInstituteName() == null ? "" : institute.getInstituteName();
        Map<String, String> values = placeholders(request, instituteName, themeColor(institute), zone(instituteId));

        // Bell: rendered subject + the summary element of the rendered body.
        List<String> userIds = users.stream().map(UserDTO::getId).filter(id -> !isBlank(id)).distinct().toList();
        if (!userIds.isEmpty()) {
            Map<String, String> generic = new HashMap<>(values);
            generic.put("recipient_name", "");
            String title = apply(template.get().getSubject(), generic).trim();
            String body = bellText(apply(template.get().getContent(), generic), title);
            sendSystemAlert(instituteId, userIds, instituteName, title, body, request.getErrorCode());
            result.put("bell_recipients", userIds.size());
        }

        result.put("emails_sent", sendEmails(instituteId, template.get(), values, users,
                setting.recipientEmails(), institute, instituteName));
        log.info("WhatsApp account alert ({}) for institute {}: {} bell, {} emails",
                request.getErrorCode(), instituteId, result.get("bell_recipients"), result.get("emails_sent"));
        return result;
    }

    /* ── who ─────────────────────────────────────────────────────────── */

    WhatsAppAccountAlertSetting setting(Institute institute) {
        if (institute == null || isBlank(institute.getSetting())) return WhatsAppAccountAlertSetting.defaults();
        try {
            JsonNode key = objectMapper.readTree(institute.getSetting()).path("setting")
                    .path(WhatsAppAccountAlertSetting.SETTING_KEY);
            return key.isMissingNode() ? WhatsAppAccountAlertSetting.defaults()
                    : WhatsAppAccountAlertSetting.from(key.path("data"));
        } catch (Exception e) {
            return WhatsAppAccountAlertSetting.defaults();
        }
    }

    /**
     * Users of the chosen roles plus the chosen members. A member counts only while they hold a
     * non-learner role at THIS institute, so a stale or foreign id never receives anything.
     * Throws when auth_service cannot answer: the caller then releases its daily claim and retries.
     */
    List<UserDTO> recipients(String instituteId, WhatsAppAccountAlertSetting setting) {
        Map<String, UserDTO> byId = new LinkedHashMap<>();
        if (!setting.recipientRoles().isEmpty()) {
            for (UserDTO u : authService.requireUsersByInstituteAndRoles(instituteId, setting.recipientRoles())) {
                if (u != null && !isBlank(u.getId())) byId.putIfAbsent(u.getId(), u);
            }
        }
        List<String> wanted = setting.recipientUserIds().stream().filter(id -> !byId.containsKey(id)).toList();
        if (!wanted.isEmpty()) {
            Map<String, List<String>> roles = authService.getActiveInstituteRolesOrNull(instituteId, wanted);
            if (roles == null) throw new IllegalStateException("auth_service could not confirm team members");
            List<String> staff = new ArrayList<>();
            for (String id : wanted) {
                List<String> r = roles.get(id);
                if (r != null && r.stream().anyMatch(role -> !STUDENT_ROLE.equalsIgnoreCase(role))) staff.add(id);
            }
            if (!staff.isEmpty()) {
                for (UserDTO u : authService.getUsersFromAuthServiceByUserIds(staff)) {
                    if (u != null && !isBlank(u.getId())) byId.putIfAbsent(u.getId(), u);
                }
            }
        }
        return new ArrayList<>(byId.values());
    }

    /* ── what ────────────────────────────────────────────────────────── */

    Optional<Template> template(String instituteId, String errorCode) {
        String coded = errorCode == null ? null : TEMPLATE_BY_CODE.get(errorCode.trim());
        Optional<Template> t = Optional.empty();
        if (coded != null) t = find(instituteId, coded);
        return t.isPresent() ? t : find(instituteId, GENERAL_TEMPLATE);
    }

    private Optional<Template> find(String instituteId, String name) {
        return templateRepository.findByInstituteIdAndNameAndType(instituteId, name, "EMAIL")
                .or(() -> templateRepository.findByInstituteIdAndNameAndType(DEFAULT_INSTITUTE_ID, name, "EMAIL"));
    }

    /** Every value is HTML-escaped; the wording itself lives in the template. */
    static Map<String, String> placeholders(WhatsAppAccountAlertRequest r, String instituteName, String themeColor,
                                            ZoneId zone) {
        Map<String, String> v = new HashMap<>();
        v.put("institute_name", esc(instituteName));
        v.put("institute_theme_color", esc(themeColor));
        v.put("whatsapp_number", esc(formatNumber(r.getBusinessPhoneNumber())));
        v.put("failed_at", esc(formatTime(r.getFailedAt(), zone)));
        v.put("error_code", esc(nz(r.getErrorCode()).trim()));
        v.put("error_message", esc(nz(r.getErrorMessage())));
        return v;
    }

    /** Text of the element with id="summary"; the subject when the template has none. */
    static String bellText(String renderedHtml, String fallback) {
        try {
            Element summary = Jsoup.parse(nz(renderedHtml)).getElementById("summary");
            String text = summary == null ? "" : summary.text().trim();
            if (text.isEmpty()) return fallback;
            return text.length() > BELL_TEXT_CHARS ? text.substring(0, BELL_TEXT_CHARS).trim() + "…" : text;
        } catch (Exception e) {
            return fallback;
        }
    }

    static String formatNumber(String digits) {
        if (isBlank(digits)) return "";
        String d = digits.trim();
        return d.startsWith("+") ? d : "+" + d;
    }

    static String formatTime(String isoInstant, ZoneId zone) {
        Instant at;
        try {
            at = Instant.parse(isoInstant);
        } catch (Exception e) {
            at = Instant.now();
        }
        return DISPLAY_TIME.format(at.atZone(zone));
    }

    private ZoneId zone(String instituteId) {
        try {
            return instituteTimezoneService.getZone(instituteId);
        } catch (Exception e) {
            return InstituteTimezoneService.DEFAULT_ZONE;
        }
    }

    /* ── send ────────────────────────────────────────────────────────── */

    private void sendSystemAlert(String instituteId, List<String> userIds, String instituteName,
                                 String title, String body, String errorCode) {
        try {
            Map<String, Object> settings = new HashMap<>();
            settings.put("priority", 3);
            settings.put("isDismissible", true);
            settings.put("showBadge", true);
            settings.put("isActive", true);
            notificationService.createSystemAlertAnnouncement(
                    instituteId, userIds, title, body, "system",
                    instituteName.isEmpty() ? "System" : instituteName, "ADMIN", settings,
                    "WHATSAPP_ACCOUNT", errorCode);
        } catch (Exception e) {
            log.warn("WhatsApp account alert: bell for institute {} failed: {}", instituteId, e.getMessage());
        }
    }

    private int sendEmails(String instituteId, Template template, Map<String, String> values, List<UserDTO> users,
                           List<String> extraEmails, Institute institute, String instituteName) {
        // address → greeting name; team members first so their name wins over a typed address.
        Map<String, String> to = new LinkedHashMap<>();
        for (UserDTO u : users) {
            if (u == null || isBlank(u.getEmail())) continue;
            to.putIfAbsent(u.getEmail().trim().toLowerCase(Locale.ROOT),
                    isBlank(u.getFullName()) ? "" : u.getFullName().trim());
        }
        for (String e : extraEmails) to.putIfAbsent(e, "");

        // Null lets the send path use the institute's own sender; never a platform address.
        String fromEmail = utilityFromEmail(institute).orElse(null);
        String fromName = instituteName.isEmpty() ? null : instituteName;
        int sent = 0;
        for (Map.Entry<String, String> r : to.entrySet()) {
            Map<String, String> perRecipient = new HashMap<>(values);
            perRecipient.put("recipient_name", esc(r.getValue()));
            try {
                notificationService.sendHtmlEmailViaUnified(r.getKey(),
                        apply(template.getSubject(), perRecipient), apply(template.getContent(), perRecipient),
                        instituteId, fromEmail, fromName, EMAIL_TYPE, "WHATSAPP_ACCOUNT_ALERT");
                sent++;
            } catch (Exception e) {
                log.warn("WhatsApp account alert: email to {} failed: {}", r.getKey(), e.getMessage());
            }
        }
        return sent;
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
