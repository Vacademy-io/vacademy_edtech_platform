package vacademy.io.admin_core_service.features.notification.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationSourceType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;
import vacademy.io.admin_core_service.features.notification.service.NotificationTemplateBindingService;
import vacademy.io.admin_core_service.features.notification.service.ResultParentContactService;
import vacademy.io.admin_core_service.features.notification.service.ResultWhatsAppTemplateService;
import vacademy.io.admin_core_service.features.parent_link.dto.CredentialTemplateConfigDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which email / WhatsApp template goes out when an assessment's results are released.
 * Bound per institute, optionally overridden per assessment; when nothing is bound the
 * seeded DEFAULT email template is used, so learners always get an email.
 *
 * <p>{@code audience=PARENT} is the same release told to the learner's parents (event
 * ASSESSMENT_RESULT_RELEASED_PARENT): bound the same way, but with no DEFAULT, so parents are
 * only messaged once an institute picks a parent template.
 */
@RestController
@RequiredArgsConstructor
public class ResultNotificationTemplateController {

    private static final NotificationEventType EVENT = NotificationEventType.ASSESSMENT_RESULT_RELEASED;
    private static final NotificationEventType PARENT_EVENT = NotificationEventType.ASSESSMENT_RESULT_RELEASED_PARENT;

    /** LEARNER (default) or PARENT. */
    static NotificationEventType eventFor(String audience) {
        if (!StringUtils.hasText(audience) || "LEARNER".equalsIgnoreCase(audience)) return EVENT;
        if ("PARENT".equalsIgnoreCase(audience)) return PARENT_EVENT;
        throw new VacademyException("Unknown audience: " + audience);
    }

    private final NotificationTemplateBindingService bindings;
    private final ResultWhatsAppTemplateService whatsAppTemplates;
    private final ResultParentContactService parentContacts;
    private final TemplateRepository templates;
    private final InstituteAccessValidator access;

    // ── Admin ──

    /** The binding at one level: the assessment's own when assessmentId is given, else the institute's. */
    @GetMapping("/admin-core-service/assessment-result-notification/v1/template")
    public ResponseEntity<CredentialTemplateConfigDTO> get(@RequestAttribute("user") CustomUserDetails user,
                                                           @RequestParam String instituteId,
                                                           @RequestParam NotificationTemplateType channel,
                                                           @RequestParam(required = false) String assessmentId,
                                                           @RequestParam(required = false) String audience) {
        access.requireInstituteStaff(user, instituteId);
        NotificationEventType event = eventFor(audience);
        return ResponseEntity.ok(StringUtils.hasText(assessmentId)
                ? bindings.get(event, NotificationSourceType.ASSESSMENT, assessmentId, channel)
                : bindings.get(event, instituteId, channel));
    }

    @PostMapping("/admin-core-service/assessment-result-notification/v1/template")
    public ResponseEntity<Void> set(@RequestAttribute("user") CustomUserDetails user,
                                    @RequestParam String instituteId,
                                    @RequestParam NotificationTemplateType channel,
                                    @RequestParam String templateId,
                                    @RequestParam(required = false) String assessmentId,
                                    @RequestParam(required = false) String audience) {
        access.requireInstituteAdmin(user, instituteId);
        NotificationEventType event = eventFor(audience);
        Template template = templates.findById(templateId).orElseThrow(() -> new VacademyException("Template not found"));
        if (!instituteId.equals(template.getInstituteId()) && !"DEFAULT".equals(template.getInstituteId())) {
            throw new VacademyException("Template belongs to another institute");
        }
        if (!channel.name().equalsIgnoreCase(template.getType())) {
            throw new VacademyException("This is a " + template.getType() + " template, not " + channel);
        }
        if (StringUtils.hasText(assessmentId)) {
            bindings.set(event, NotificationSourceType.ASSESSMENT, assessmentId, channel, templateId);
        } else {
            bindings.set(event, instituteId, channel, templateId);
        }
        return ResponseEntity.ok().build();
    }

    /**
     * Picks a template from the WhatsApp template builder by name. It has no admin_core row until
     * it is first picked; {@link ResultWhatsAppTemplateService#adopt} checks it (approved; a Document
     * header for learners, Document or text-only for parents) and makes one, which is then bound
     * like any other template.
     */
    @PostMapping("/admin-core-service/assessment-result-notification/v1/template/whatsapp")
    public ResponseEntity<CredentialTemplateConfigDTO> setWhatsApp(@RequestAttribute("user") CustomUserDetails user,
                                                                   @RequestParam String instituteId,
                                                                   @RequestParam String templateName,
                                                                   @RequestParam(required = false) String language,
                                                                   @RequestParam(required = false) String assessmentId,
                                                                   @RequestParam(required = false) String audience,
                                                                   // The WhatsApp number it goes from; none = the default number.
                                                                   @RequestParam(required = false) String whatsappSender) {
        access.requireInstituteAdmin(user, instituteId);
        NotificationEventType event = eventFor(audience);
        Template template = whatsAppTemplates.adopt(instituteId, templateName, language, event == PARENT_EVENT,
                whatsappSender);
        NotificationTemplateType channel = NotificationTemplateType.WHATSAPP;
        if (StringUtils.hasText(assessmentId)) {
            bindings.set(event, NotificationSourceType.ASSESSMENT, assessmentId, channel, template.getId(),
                    whatsappSender);
            return ResponseEntity.ok(bindings.get(event, NotificationSourceType.ASSESSMENT, assessmentId, channel));
        }
        bindings.set(event, instituteId, channel, template.getId(), whatsappSender);
        return ResponseEntity.ok(bindings.get(event, instituteId, channel));
    }

    @DeleteMapping("/admin-core-service/assessment-result-notification/v1/template")
    public ResponseEntity<Void> clear(@RequestAttribute("user") CustomUserDetails user,
                                      @RequestParam String instituteId,
                                      @RequestParam NotificationTemplateType channel,
                                      @RequestParam(required = false) String assessmentId,
                                      @RequestParam(required = false) String audience) {
        access.requireInstituteAdmin(user, instituteId);
        NotificationEventType event = eventFor(audience);
        if (StringUtils.hasText(assessmentId)) {
            bindings.clear(event, NotificationSourceType.ASSESSMENT, assessmentId, channel);
        } else {
            bindings.clear(event, instituteId, channel);
        }
        return ResponseEntity.ok().build();
    }

    // ── Internal (assessment_service, HMAC) ──

    /**
     * The template to send for this assessment on this channel: the assessment's own binding,
     * else the institute's, else the DEFAULT one (learners only: parents get nothing unless a
     * parent template is bound). A binding to another institute's template is ignored. Empty body
     * (204) when nothing applies (normal for WhatsApp, and for parents).
     */
    @GetMapping("/admin-core-service/internal/v1/assessment-result-notification/resolve")
    public ResponseEntity<Map<String, Object>> resolve(@RequestParam("institute_id") String instituteId,
                                                       @RequestParam(value = "assessment_id", required = false) String assessmentId,
                                                       @RequestParam("template_type") NotificationTemplateType channel,
                                                       @RequestParam(value = "audience", required = false) String audience) {
        NotificationEventType event = eventFor(audience);
        Object[][] levels = event == PARENT_EVENT
                ? new Object[][]{
                        {NotificationSourceType.ASSESSMENT, assessmentId, "ASSESSMENT"},
                        {NotificationSourceType.INSTITUTE, instituteId, "INSTITUTE"},
                }
                : new Object[][]{
                        {NotificationSourceType.ASSESSMENT, assessmentId, "ASSESSMENT"},
                        {NotificationSourceType.INSTITUTE, instituteId, "INSTITUTE"},
                        {NotificationSourceType.INSTITUTE, "DEFAULT", "DEFAULT"},
                };
        for (Object[] level : levels) {
            String sourceId = (String) level[1];
            if (!StringUtils.hasText(sourceId)) continue;
            CredentialTemplateConfigDTO bound = bindings.get(event, (NotificationSourceType) level[0], sourceId, channel);
            if (bound == null || !StringUtils.hasText(bound.getTemplateId())) continue;
            Template t = templates.findById(bound.getTemplateId()).orElse(null);
            if (t == null || "INACTIVE".equalsIgnoreCase(t.getStatus())) continue;
            if (!instituteId.equals(t.getInstituteId()) && !"DEFAULT".equals(t.getInstituteId())) continue;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("template_id", t.getId());
            out.put("name", t.getName());
            out.put("type", t.getType());
            out.put("subject", t.getSubject());
            out.put("content", t.getContent());
            out.put("content_type", t.getContentType());
            out.put("setting_json", t.getSettingJson());
            out.put("dynamic_parameters", t.getDynamicParameters());
            out.put("level", level[2]);
            // WhatsApp: the number the binding sends from; absent = the default number.
            if (StringUtils.hasText(bound.getWhatsappSender())) {
                out.put("whatsapp_sender", bound.getWhatsappSender());
            }
            // Lets the caller tell a parent template from the learner's: an older build ignores
            // ?audience and answers with the learner's (or DEFAULT) template.
            out.put("audience", event == PARENT_EVENT ? "PARENT" : "LEARNER");
            return ResponseEntity.ok(out);
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * The parents of these learners, from their profiles: father, mother and guardian, each with
     * whatever mobile and email is on record. Body: learner user ids. Learners with no parent
     * contact are left out.
     */
    @PostMapping("/admin-core-service/internal/v1/assessment-result-notification/parent-contacts")
    public ResponseEntity<List<ResultParentContactService.LearnerParents>> parentContacts(@RequestBody List<String> userIds) {
        return ResponseEntity.ok(parentContacts.forLearners(userIds));
    }
}
