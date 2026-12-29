package vacademy.io.assessment_service.features.assessment.notification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentNotificationMetadataRepository;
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
    /** Log source of the parents' copy, so a parent's message is told apart from the learner's. */
    public static final String PARENT_SOURCE = "ASSESSMENT_REPORT_PARENT";

    private final AdminCoreServiceClient adminCore;
    private final NotificationService notificationService;
    private final FileService fileService;
    /** Profile phone for learners whose registration has none; null = registration phone only. */
    private final AuthService authService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /** Each assessment's Notify Parents choice; null (unit tests) = follow the institute. */
    private AssessmentNotificationMetadataRepository notificationMetadata;

    @Autowired(required = false)
    void setNotificationMetadata(AssessmentNotificationMetadataRepository notificationMetadata) {
        this.notificationMetadata = notificationMetadata;
    }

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

    /**
     * The parents' templates (event ASSESSMENT_RESULT_RELEASED_PARENT). Either may be null: nothing
     * goes to parents on a channel without one.
     */
    public record Parents(Map<String, Object> email, Map<String, Object> whatsapp) {
        public boolean hasAny() {
            return hasText(email, "content") || hasText(whatsapp, "name");
        }

        private static boolean hasText(Map<String, Object> t, String key) {
            return t != null && t.get(key) instanceof String v && StringUtils.hasText(v);
        }
    }

    /** The templates for one release, looked up once. {@code parents} is null when parents are not told. */
    public record Templates(Map<String, Object> email, Map<String, Object> whatsapp, Parents parents) {
        public Templates(Map<String, Object> email, Map<String, Object> whatsapp) {
            this(email, whatsapp, null);
        }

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

    /**
     * The templates of one release. {@code parents} is null, so no parent is messaged, when the
     * institute turned its Parents switch off or this assessment's Notify Parents box is unticked;
     * the parent templates are then not even looked up.
     */
    public Templates resolve(String instituteId, String assessmentId) {
        return new Templates(adminCore.resolveResultTemplate(instituteId, assessmentId, "EMAIL"),
                adminCore.resolveResultTemplate(instituteId, assessmentId, "WHATSAPP"),
                parentsTold(instituteId, assessmentId)
                        ? new Parents(adminCore.resolveResultTemplate(instituteId, assessmentId, "EMAIL", "PARENT"),
                        adminCore.resolveResultTemplate(instituteId, assessmentId, "WHATSAPP", "PARENT"))
                        : null);
    }

    /**
     * Parents hear about this release unless the assessment says no (Notify Parents box unticked)
     * or the institute's Parents switch is off. An assessment that never made the choice follows
     * the institute. A failed read of the assessment's choice also follows the institute.
     */
    boolean parentsTold(String instituteId, String assessmentId) {
        if (notificationMetadata != null && StringUtils.hasText(assessmentId)) {
            try {
                if (notificationMetadata.findParentReportOnRelease(assessmentId).contains(Boolean.FALSE)) {
                    return false;
                }
            } catch (Exception e) {
                log.warn("[result-notify] Notify Parents choice of assessment {} not read: {}", assessmentId,
                        e.getMessage());
            }
        }
        return adminCore.isParentResultNotificationEnabled(instituteId);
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
                recipients, "document", SOURCE, assessmentId, sender(t));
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
        // The names institutes' own result templates use for the same values.
        putIfBlank(vars, "test_name", vars.get("assessment_name"));
        putIfBlank(vars, "marks", vars.get("score"));
        putIfBlank(vars, "total_marks", vars.get("max_score"));
        return vars;
    }

    private static void putIfBlank(Map<String, String> vars, String key, String value) {
        if (StringUtils.hasText(value) && !StringUtils.hasText(vars.get(key))) vars.put(key, value);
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

    // ── Parents ──

    /**
     * Tells the learners' parents (father, mother, guardian on the learner's profile) through the
     * parent templates, when any is bound. WhatsApp: a Document template carries the same PDF as
     * the learner's message (and is skipped for a learner without one); a text-only template is
     * sent as text. Email: the PDF attached. A parent number or address that is the learner's own
     * is skipped, so nobody gets the result twice.
     *
     * @return how many parent messages were handed to the notification service
     */
    public int sendToParents(List<Item> items, String assessmentId, String instituteId, Templates templates) {
        Parents parents = templates == null ? null : templates.parents();
        if (parents == null || !parents.hasAny() || items == null || items.isEmpty()) return 0;
        List<Item> reachable = new ArrayList<>();
        for (Item item : items) {
            var reg = item.attempt() == null ? null : item.attempt().getRegistration();
            if (reg != null && !ApiCandidatePolicy.isApi(reg) && StringUtils.hasText(reg.getUserId())) reachable.add(item);
        }
        if (reachable.isEmpty()) return 0;
        Map<String, List<Map<String, Object>>> contactsByUser = new HashMap<>();
        for (Map<String, Object> row : adminCore.getParentContacts(
                reachable.stream().map(i -> i.attempt().getRegistration().getUserId()).distinct().toList())) {
            Object userId = row.get("user_id");
            Object contacts = row.get("contacts");
            if (userId != null && contacts instanceof List<?> list) {
                List<Map<String, Object>> cs = new ArrayList<>();
                for (Object c : list) {
                    if (c instanceof Map<?, ?> m) {
                        @SuppressWarnings("unchecked") Map<String, Object> cm = (Map<String, Object>) m;
                        cs.add(cm);
                    }
                }
                contactsByUser.put(userId.toString(), cs);
            }
        }
        if (contactsByUser.isEmpty()) return 0;
        int sent = 0;
        try {
            sent += sendParentWhatsApps(reachable, contactsByUser, assessmentId, instituteId, parents.whatsapp());
        } catch (Exception e) {
            log.error("[result-notify] parent WhatsApp failed for assessment {}", assessmentId, e);
        }
        try {
            sent += sendParentEmails(reachable, contactsByUser, assessmentId, instituteId, parents.email());
        } catch (Exception e) {
            log.error("[result-notify] parent email failed for assessment {}", assessmentId, e);
        }
        return sent;
    }

    private int sendParentWhatsApps(List<Item> items, Map<String, List<Map<String, Object>>> contactsByUser,
                                    String assessmentId, String instituteId, Map<String, Object> t) {
        if (t == null || !StringUtils.hasText((String) t.get("name"))) return 0;
        boolean document = !"NONE".equalsIgnoreCase(setting(t, "header_type"));
        Map<String, String> profilePhones = profilePhones(items);
        List<UnifiedSendRequest.Recipient> recipients = new ArrayList<>();
        for (Item item : items) {
            var reg = item.attempt().getRegistration();
            List<Map<String, Object>> contacts = contactsByUser.get(reg.getUserId());
            if (contacts == null) continue;
            String url = null;
            if (document) {
                url = documentUrl(item);
                if (!StringUtils.hasText(url)) continue;
            }
            String learnerPhone = StringUtils.hasText(reg.getPhoneNumber()) ? reg.getPhoneNumber() : profilePhones.get(reg.getUserId());
            for (Map<String, Object> c : contacts) {
                String mobile = str(c.get("mobile"));
                if (!StringUtils.hasText(mobile) || samePhone(mobile, learnerPhone)) continue;
                Map<String, String> vars = parentVariables(item, c);
                if (url != null) vars.put("_headerUrl", url);
                recipients.add(UnifiedSendRequest.Recipient.builder()
                        .phone(mobile)
                        .name(vars.get("parent_name"))
                        .variables(vars)
                        .build());
            }
        }
        if (recipients.isEmpty()) return 0;
        boolean ok = notificationService.sendWhatsAppTemplate(instituteId, (String) t.get("name"), language(t),
                recipients, document ? "document" : null, PARENT_SOURCE, assessmentId, sender(t));
        if (!ok) log.warn("[result-notify] parent WhatsApp batch for assessment {} was not accepted", assessmentId);
        return ok ? recipients.size() : 0;
    }

    private int sendParentEmails(List<Item> items, Map<String, List<Map<String, Object>>> contactsByUser,
                                 String assessmentId, String instituteId, Map<String, Object> t) {
        if (t == null || !StringUtils.hasText((String) t.get("content"))) return 0;
        List<AttachmentUsersDTO> users = new ArrayList<>();
        for (Item item : items) {
            var reg = item.attempt().getRegistration();
            List<Map<String, Object>> contacts = contactsByUser.get(reg.getUserId());
            if (contacts == null || item.pdf() == null) continue;
            for (Map<String, Object> c : contacts) {
                String email = str(c.get("email"));
                if (!StringUtils.hasText(email) || email.equalsIgnoreCase(Objects.toString(reg.getUserEmail(), ""))) continue;
                AttachmentUsersDTO user = new AttachmentUsersDTO();
                user.setChannelId(email);
                user.setPlaceholders(parentVariables(item, c));
                AttachmentUsersDTO.AttachmentDTO att = new AttachmentUsersDTO.AttachmentDTO();
                att.setAttachmentName(fileName(item));
                att.setAttachment(Base64.getEncoder().encodeToString(item.pdf()));
                user.setAttachments(List.of(att));
                users.add(user);
            }
        }
        if (users.isEmpty()) return 0;
        AttachmentNotificationDTO dto = AttachmentNotificationDTO.builder().build();
        dto.setSubject(StringUtils.hasText((String) t.get("subject")) ? (String) t.get("subject")
                : "{{student_name}}'s result for {{assessment_name}}");
        dto.setBody((String) t.get("content"));
        dto.setSource(PARENT_SOURCE);
        dto.setSourceId(assessmentId);
        dto.setNotificationType("EMAIL");
        dto.setUsers(users);
        notificationService.sendAttachmentEmailToUsers(dto, instituteId);
        return users.size();
    }

    /** The learner's values plus who the parent is ({{parent_name}}, {{relation}}). */
    private static Map<String, String> parentVariables(Item item, Map<String, Object> contact) {
        Map<String, String> vars = withLearnerBasics(item);
        String name = str(contact.get("name"));
        vars.put("parent_name", StringUtils.hasText(name) ? name : "Parent");
        String relation = str(contact.get("relation"));
        if (StringUtils.hasText(relation)) vars.put("relation", relation.toLowerCase(Locale.ROOT));
        return vars;
    }

    /** A link to the PDF the learner's WhatsApp carries; null when there is none. */
    private String documentUrl(Item item) {
        String fileId = StringUtils.hasText(item.documentFileId()) ? item.documentFileId()
                : item.attempt().getReportPdfFileId();
        if (!StringUtils.hasText(fileId)) return null;
        try {
            return fileService.getPublicUrlForFileId(fileId);
        } catch (Exception e) {
            log.warn("[result-notify] no link for report of attempt {}: {}", item.attempt().getId(), e.getMessage());
            return null;
        }
    }

    private static boolean samePhone(String a, String b) {
        if (!StringUtils.hasText(a) || !StringUtils.hasText(b)) return false;
        String x = a.replaceAll("\\D", "");
        String y = b.replaceAll("\\D", "");
        if (x.length() > 10) x = x.substring(x.length() - 10);
        if (y.length() > 10) y = y.substring(y.length() - 10);
        return !x.isEmpty() && x.equals(y);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private String setting(Map<String, Object> t, String key) {
        try {
            String setting = (String) t.get("setting_json");
            if (StringUtils.hasText(setting)) {
                return objectMapper.readTree(setting).path(key).asText("");
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "";
    }

    /** The WhatsApp number the binding sends from (admin_core resolve), or null for the default number. */
    private static String sender(Map<String, Object> t) {
        return t != null && t.get("whatsapp_sender") instanceof String s && StringUtils.hasText(s) ? s.trim() : null;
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
