package vacademy.io.admin_core_service.features.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.engagement.client.EngagementInternalClients;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.regex.Pattern;

/**
 * Lets an institute send a template made in the WhatsApp template builder when results are released.
 *
 * <p>The builder keeps its templates in notification_service. The result binding and its resolver
 * point at an admin_core {@code templates} row instead (the send only needs its name and language),
 * and the builder never creates one, so an approved template could not be picked in Assessment
 * settings. {@link #adopt} checks the builder's template and creates that row on first use, or
 * refreshes it.
 */
@Service
@RequiredArgsConstructor
public class ResultWhatsAppTemplateService {

    /** Meta template names: lowercase letters, digits, underscores. Also keeps the lookup route URL-safe. */
    private static final Pattern NAME = Pattern.compile("^[a-z0-9_]{1,512}$");
    /** Meta language codes: en, hi, en_US, pt_BR, ... */
    private static final Pattern LANGUAGE = Pattern.compile("^[A-Za-z]{2,3}(_[A-Za-z]{2,4})?$");

    private final EngagementInternalClients notificationClient;
    private final TemplateRepository templates;

    /**
     * The admin_core row for this institute's approved WhatsApp template {@code templateName}.
     * The template must carry a Document header: that is where the learner's report PDF goes.
     */
    @Transactional
    public Template adopt(String instituteId, String templateName, String language) {
        return adopt(instituteId, templateName, language, false);
    }

    /**
     * As {@link #adopt(String, String, String)}; {@code textAllowed} also accepts a template with no
     * media header (parents can be told the result in plain text, with the marks as variables). The
     * header type is kept in setting_json, so the send attaches the PDF only to a Document template.
     */
    @Transactional
    public Template adopt(String instituteId, String templateName, String language, boolean textAllowed) {
        return adopt(instituteId, templateName, language, textAllowed, null);
    }

    /** As above, checking the copy of the template on the WhatsApp number it will go from. */
    public Template adopt(String instituteId, String templateName, String language, boolean textAllowed,
                          String whatsappSender) {
        String lang = StringUtils.hasText(language) ? language.trim() : "en";
        if (templateName == null || !NAME.matcher(templateName).matches()) {
            throw new VacademyException("Not a WhatsApp template name: " + templateName);
        }
        if (!LANGUAGE.matcher(lang).matches()) {
            throw new VacademyException("Not a WhatsApp template language: " + lang);
        }

        JsonNode builderTemplate = (StringUtils.hasText(whatsappSender)
                ? notificationClient.getWhatsAppTemplateByName(instituteId, templateName, lang, whatsappSender)
                : notificationClient.getWhatsAppTemplateByName(instituteId, templateName, lang));
        if (builderTemplate == null || !builderTemplate.hasNonNull("id")) {
            throw new VacademyException("There is no WhatsApp template called " + templateName + " (" + lang + ")");
        }
        String status = builderTemplate.path("status").asText("");
        if (!"APPROVED".equalsIgnoreCase(status)) {
            throw new VacademyException("WhatsApp template " + templateName + " is " + status
                    + ". Only a template approved by WhatsApp can be sent.");
        }
        String headerType = builderTemplate.path("headerType").asText("NONE").toUpperCase(java.util.Locale.ROOT);
        boolean document = "DOCUMENT".equals(headerType);
        boolean text = "NONE".equals(headerType) || "TEXT".equals(headerType) || headerType.isEmpty();
        if (!document && !(textAllowed && text)) {
            throw new VacademyException(textAllowed
                    ? "WhatsApp template " + templateName + " has an image or video header; use a Document or text-only template."
                    : "WhatsApp template " + templateName + " has no Document header, so it cannot carry the report PDF.");
        }
        // The result send fills body variables only; a {{n}} in a text header would go out empty and Meta rejects it.
        if ("TEXT".equals(headerType) && builderTemplate.path("headerText").asText("").contains("{{")) {
            throw new VacademyException("WhatsApp template " + templateName
                    + " has a variable in its header; use a template whose header has no variables.");
        }

        Template row = templates.findByInstituteIdAndName(instituteId, templateName).orElse(null);
        if (row != null && !"WHATSAPP".equalsIgnoreCase(row.getType())) {
            throw new VacademyException("A " + row.getType() + " template is already called " + templateName
                    + ". Rename one of them to use it here.");
        }
        if (row == null) {
            row = Template.builder()
                    .type("WHATSAPP")
                    .vendorId("META")
                    .instituteId(instituteId)
                    .name(templateName)
                    .contentType("TEXT")
                    .build();
        }
        JsonNode variables = builderTemplate.path("bodyVariableNames");
        row.setContent(builderTemplate.path("bodyText").asText(null));
        row.setSettingJson("{\"language_code\":\"" + lang + "\",\"header_type\":\"" + (document ? "DOCUMENT" : "NONE") + "\"}");
        row.setDynamicParameters(variables.isArray() ? variables.toString() : "[]");
        row.setTemplateCategory(builderTemplate.path("category").asText(null));
        row.setStatus("ACTIVE");
        return templates.save(row);
    }
}
