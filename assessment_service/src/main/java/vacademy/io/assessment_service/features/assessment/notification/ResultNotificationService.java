package vacademy.io.assessment_service.features.assessment.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.auth_service.service.AuthService;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.notification.dto.unified.UnifiedSendRequest;
import vacademy.io.assessment_service.features.notification.service.NotificationService;
import vacademy.io.assessment_service.features.open_evaluation.policy.ApiCandidatePolicy;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.media.service.FileService;
import vacademy.io.common.notification.dto.AttachmentNotificationDTO;
import vacademy.io.common.notification.dto.AttachmentUsersDTO;

import java.util.*;

/**
 * The learner's result notification when results are released: an email with the report PDF
 * attached, and a WhatsApp template with the PDF as its document when one is bound.
 *
 * <p>Templates come from admin_core (event ASSESSMENT_RESULT_RELEASED): the assessment's own
 * binding, else the institute's, else the seeded DEFAULT email. Every per-learner value the
 * report shows (student_name, score, rank, scholarship_percent, ...) can be used as
 * {{placeholder}} in the email, or by name as a WhatsApp template variable.
 */
@Slf4j
@Service
public class ResultNotificationService {

    public static final String SOURCE = "ASSESSMENT_REPORT";

    private final AdminCoreServiceClient adminCore;
    private final NotificationService notificationService;
    private final FileService fileService;
    /** Profile phone for learners whose registration has none; null = registration phone only. */
    private final AuthService authService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ResultNotificationService(AdminCoreServiceClient adminCore, NotificationService notificationService,
                                     FileService fileService) {
        this(adminCore, notificationService, fileService, null);
    }

    @Autowired
    public ResultNotificationService(AdminCoreServiceClient adminCore, NotificationService notificationService,
                                     FileService fileService, AuthService authService) {
        this.adminCore = adminCore;
        this.notificationService = notificationService;
        this.fileService = fileService;
        this.authService = authService;
    }

    /**
     * One learner's report and the values their messages use. {@code documentFileId} is the file the
     * WhatsApp carries when it is not the attempt's stored report (a manual test's checked copy, or a
     * report uploaded only for the message); null = the attempt's {@code report_pdf_file_id}.
     */
    public record Item(StudentAttempt attempt, byte[] pdf, Map<String, String> variables, String documentFileId) {
        public Item(StudentAttempt attempt, byte[] pdf, Map<String, String> variables) {
            this(attempt, pdf, variables, null);
        }
    }

    /** The templates for one release, looked up once. */
    public record Templates(Map<String, Object> email, Map<String, Object> whatsapp) {
        /** Where the email template was bound: ASSESSMENT, INSTITUTE or DEFAULT; null when none resolved. */
        public String emailLevel() {
            return email == null || email.get("level") == null ? null : email.get("level").toString();
        }

        /** A WhatsApp template is bound, so the release sends one. */
        public boolean hasWhatsApp() {
            return whatsapp != null && whatsapp.get("name") instanceof String name && StringUtils.hasText(name);
        }
    }

    /**
     * The templates of the one "your result was updated" message (submission review, Send
     * updated result): the built-in email only. Not the institute's ASSESSMENT_RESULT_RELEASED
     * email or WhatsApp - those say the result is out, and resending them is the "result
     * released" message again (owner decision 4: one update message).
     */
    public static Templates updated(String assessmentName) {
        Map<String, Object> email = new HashMap<>();
        email.put("subject", AssessmentNotificationEmailBody.resultUpdatedSubject(assessmentName));
        email.put("content", AssessmentNotificationEmailBody.getResultUpdatedBody());
        return new Templates(email, null);
    }

    public Templates resolve(String instituteId, String assessmentId) {
        return new Templates(adminCore.resolveResultTemplate(instituteId, assessmentId, "EMAIL"),
                adminCore.resolveResultTemplate(instituteId, assessmentId, "WHATSAPP"));
    }

    // ── Email ──

    /** Sends the result email with the PDF attached. Falls back to the built-in body if no template resolves. */
    public void sendEmails(List<Item> items, String assessmentId, String instituteId, Templates templates) {
        List<AttachmentUsersDTO> users = new ArrayList<>();
        for (Item item : items) {
            var reg = item.attempt().getRegistration();
            if (reg == null || !ApiCandidatePolicy.mayMessage(reg) || !StringUtils.hasText(reg.getUserEmail()) || item.pdf() == null) continue;
            Map<String, String> placeholders = new HashMap<>(item.variables() == null ? Map.of() : item.variables());
            placeholders.putIfAbsent("learner_name", Objects.toString(reg.getParticipantName(), ""));
            placeholders.putIfAbsent("student_name", Objects.toString(reg.getParticipantName(), ""));
            AttachmentUsersDTO user = new AttachmentUsersDTO();
            user.setChannelId(reg.getUserEmail());
            user.setUserId(reg.getUserId());
            user.setPlaceholders(placeholders);
            AttachmentUsersDTO.AttachmentDTO att = new AttachmentUsersDTO.AttachmentDTO();
            att.setAttachmentName(fileName(item));
            att.setAttachment(Base64.getEncoder().encodeToString(item.pdf()));
            user.setAttachments(List.of(att));
            users.add(user);
        }
        if (users.isEmpty()) return;

        Map<String, Object> t = templates == null ? null : templates.email();
        AttachmentNotificationDTO dto = AttachmentNotificationDTO.builder().build();
        if (t != null && StringUtils.hasText((String) t.get("content"))) {
            dto.setSubject(StringUtils.hasText((String) t.get("subject")) ? (String) t.get("subject") : "Your result for {{assessment_name}} is ready");
            dto.setBody((String) t.get("content"));
        } else {
            dto.setSubject("Your result for {{assessment_name}} is ready");
            AdminCoreServiceClient.LearnerMailInstitute institute = learnerMailInstitute(instituteId);
            dto.setBody(AssessmentNotificationEmailBody.getAssessmentReportBody(
                    institute != null ? institute.name() : null, institute != null ? institute.themeCode() : null));
        }
        dto.setSource(SOURCE);
        dto.setSourceId(assessmentId);
        dto.setNotificationType("EMAIL");
        dto.setUsers(users);
        notificationService.sendAttachmentEmailToUsers(dto, instituteId);
    }

    // ── WhatsApp ──

    /**
     * Sends the bound WhatsApp template with each learner's report as the document header.
     * The phone is the registration's, else the learner's profile phone (batch registrations
     * often carry none). Learners whose report was not uploaded (no file id) or who have no
     * phone at all are skipped.
     *
     * @return how many learners were handed to the notification service
     */
    public int sendWhatsApps(List<Item> items, String assessmentId, String instituteId, Templates templates) {
        Map<String, Object> t = templates == null ? null : templates.whatsapp();
        if (t == null || !StringUtils.hasText((String) t.get("name"))) return 0;
        Map<String, String> profilePhones = profilePhones(items);
        List<UnifiedSendRequest.Recipient> recipients = new ArrayList<>();
        for (Item item : items) {
            var reg = item.attempt().getRegistration();
            if (reg == null || ApiCandidatePolicy.isApi(reg)) continue;
            String phone = StringUtils.hasText(reg.getPhoneNumber()) ? reg.getPhoneNumber()
                    : profilePhones.get(reg.getUserId());
            if (!StringUtils.hasText(phone)) continue;
            String fileId = StringUtils.hasText(item.documentFileId()) ? item.documentFileId()
                    : item.attempt().getReportPdfFileId();
            if (!StringUtils.hasText(fileId)) continue;
            String url;
            try {
                url = fileService.getPublicUrlForFileId(fileId);
            } catch (Exception e) {
                log.warn("[result-notify] no link for report of attempt {}: {}", item.attempt().getId(), e.getMessage());
                continue;
            }
            if (!StringUtils.hasText(url)) continue;
            Map<String, String> vars = withLearnerBasics(item);
            vars.put("_headerUrl", url);
            recipients.add(UnifiedSendRequest.Recipient.builder()
                    .phone(phone)
                    .name(reg.getParticipantName())
                    .userId(reg.getUserId())
                    .variables(vars)
                    .build());
        }
        if (recipients.isEmpty()) return 0;
        boolean ok = notificationService.sendWhatsAppTemplate(instituteId, (String) t.get("name"), language(t),
                recipients, "document", SOURCE, assessmentId);
        if (!ok) log.warn("[result-notify] WhatsApp batch for assessment {} was not accepted", assessmentId);
        return ok ? recipients.size() : 0;
    }

    /**
     * The item's values plus the learner's name and the test name when the caller had none (a
     * manual test's checked-copy release loads no report values). A blank WhatsApp variable is
     * dropped before Meta and the send fails, so the common ones are always filled.
     */
    private static Map<String, String> withLearnerBasics(Item item) {
        Map<String, String> vars = new HashMap<>(item.variables() == null ? Map.of() : item.variables());
        var reg = item.attempt().getRegistration();
        String name = reg.getParticipantName() == null ? "" : reg.getParticipantName().trim();
        if (StringUtils.hasText(name)) {
            putIfBlank(vars, "student_name", name);
            putIfBlank(vars, "learner_name", name);
            putIfBlank(vars, "first_name", name.split("\\s+")[0]);
        }
        if (reg.getAssessment() != null && StringUtils.hasText(reg.getAssessment().getName())) {
            putIfBlank(vars, "assessment_name", reg.getAssessment().getName());
        }
        return vars;
    }

    private static void putIfBlank(Map<String, String> vars, String key, String value) {
        if (!StringUtils.hasText(vars.get(key))) vars.put(key, value);
    }

    /**
     * Profile phone by user id, for the learners whose registration has no phone. One auth lookup
     * per batch; empty when there is nobody to look up or the lookup fails (they are then skipped).
     */
    private Map<String, String> profilePhones(List<Item> items) {
        if (authService == null) return Map.of();
        Set<String> userIds = new LinkedHashSet<>();
        for (Item item : items) {
            var reg = item.attempt() == null ? null : item.attempt().getRegistration();
            if (reg != null && !ApiCandidatePolicy.isApi(reg) && !StringUtils.hasText(reg.getPhoneNumber())
                    && StringUtils.hasText(reg.getUserId())) {
                userIds.add(reg.getUserId());
            }
        }
        if (userIds.isEmpty()) return Map.of();
        Map<String, String> phones = new HashMap<>();
        try {
            for (UserDTO user : authService.getUsersByIds(new ArrayList<>(userIds))) {
                if (user != null && StringUtils.hasText(user.getId()) && StringUtils.hasText(user.getMobileNumber())) {
                    phones.put(user.getId(), user.getMobileNumber().trim());
                }
            }
        } catch (Exception e) {
            log.warn("[result-notify] profile phone lookup failed for {} learner(s): {}", userIds.size(), e.getMessage());
        }
        return phones;
    }

    private String language(Map<String, Object> t) {
        try {
            String setting = (String) t.get("setting_json");
            if (StringUtils.hasText(setting)) {
                JsonNode n = objectMapper.readTree(setting);
                for (String key : new String[]{"language_code", "languageCode", "language"}) {
                    if (StringUtils.hasText(n.path(key).asText(""))) return n.path(key).asText();
                }
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "en";
    }

    /** Name and theme for the built-in email; null (neutral, unsigned) when admin_core cannot be read. */
    private AdminCoreServiceClient.LearnerMailInstitute learnerMailInstitute(String instituteId) {
        try {
            return adminCore.getLearnerMailInstitute(instituteId);
        } catch (Exception e) {
            log.warn("[result-notify] institute {} unavailable for the built-in email: {}", instituteId, e.getMessage());
            return null;
        }
    }

    private static String fileName(Item item) {
        String name = item.variables() == null ? null : item.variables().get("assessment_name");
        String safe = (name == null ? "Result" : name).replaceAll("[^A-Za-z0-9 _.-]", "").trim();
        return (safe.isEmpty() ? "Result" : safe) + ".pdf";
    }
}
