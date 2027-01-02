package vacademy.io.admin_core_service.features.applications.messages;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.commerce.notify.CommerceWhatsAppTemplateStatus;
import vacademy.io.admin_core_service.features.engagement.client.EngagementInternalClients;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** WhatsApp accepts only wording Meta has approved: asks for the approval and knows how far it is. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageWhatsApp {

    static final String APPROVED = "APPROVED";
    static final String REJECTED = "REJECTED";

    private final CommerceWhatsAppTemplateStatus statuses;
    private final EngagementInternalClients client;
    private final MessageRepository messages;

    /** META, another provider whose wording is approved elsewhere, or null when WhatsApp is not connected. */
    public String provider(String instituteId) {
        return statuses.provider(instituteId);
    }

    boolean canAsk(String instituteId) {
        return "META".equals(provider(instituteId));
    }

    String status(Message message, String language) {
        String name = message.getWhatsappWaiting() != null ? message.getWhatsappWaiting() : message.getWhatsappTemplate();
        return name == null ? null : statuses.status(message.getInstituteId(), name, language);
    }

    /** Approved wording and the blanks it has, which are older than the text on screen while a change waits. */
    record Wording(String name, List<String> blanks) {
    }

    /** The approved wording to send with, taking up a new one as soon as it is approved. Null = cannot be sent yet. */
    Wording ready(Message message, String language) {
        String waiting = message.getWhatsappWaiting();
        if (waiting != null && APPROVED.equals(statuses.status(message.getInstituteId(), waiting, language))
                && messages.useApproved(message.getId(), waiting) == 1) {
            message.setWhatsappTemplate(waiting);
            message.setWhatsappWaiting(null);
        }
        String name = message.getWhatsappTemplate();
        if (name == null) return null;
        CommerceWhatsAppTemplateStatus.Template template = statuses.read(message.getInstituteId(), name, language);
        if (!APPROVED.equals(template.status())) return null;
        return new Wording(name, template.bodyVariableNames() == null ? List.of() : template.bodyVariableNames());
    }

    boolean isRejected(Message message, String language) {
        return message.getWhatsappTemplate() == null && REJECTED.equals(status(message, language));
    }

    static String category(Moment moment) {
        return moment == Moment.INVITE ? "MARKETING" : "UTILITY";
    }

    /** Asks for approval of wording nobody asked about yet. Never throws: the message is saved either way. */
    void ask(Message message, String language, String userId) {
        String name = message.getWhatsappWaiting();
        if (name == null) return;
        try {
            JsonNode known = client.getWhatsAppTemplateByName(message.getInstituteId(), name, language);
            String id = known == null || !known.hasNonNull("id") ? null : known.path("id").asText();
            if (id != null && !"DRAFT".equalsIgnoreCase(known.path("status").asText())) return;
            if (id == null) {
                JsonNode made = client.createWhatsAppTemplateDraft(draft(message, name, language, userId));
                id = made == null ? null : made.path("id").asText(null);
            }
            if (id != null) client.submitWhatsAppTemplate(id);
        } catch (RuntimeException e) {
            log.warn("admission_messages.approval_not_asked messageId={}: {}", message.getId(), e.getClass().getSimpleName());
        } finally {
            statuses.forget(message.getInstituteId());
        }
    }

    static Map<String, Object> draft(Message message, String name, String language, String userId) {
        List<String> blanks = MessageTexts.blanks(message.getBody());
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("instituteId", message.getInstituteId());
        dto.put("name", name);
        dto.put("language", language);
        dto.put("category", category(message.getMoment()));
        dto.put("headerType", "NONE");
        dto.put("bodyText", MessageTexts.numbered(message.getBody()));
        dto.put("bodyVariableNames", blanks);
        dto.put("bodySampleValues", blanks.stream().map(MessageTexts.BLANKS::get).toList());
        dto.put("createdBy", userId);
        return dto;
    }
}
