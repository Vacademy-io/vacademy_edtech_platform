package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_timetable.service.ClassPlaceService;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.entity.LiveSession;
import vacademy.io.admin_core_service.features.live_session.entity.SessionSchedule;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification.util.PhoneCountryUtil;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.common.institute.entity.Institute;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Live-class messages over WhatsApp (the "WhatsApp" channel in the class wizard).
 *
 * <p>WhatsApp can only send a Meta-approved template, so each message kind uses the template the
 * institute picked under Settings → Live Sessions → WhatsApp messages, stored in the
 * {@code LIVE_SESSION_SETTING} institute setting as
 * {@code whatsappTemplates.<MESSAGE> = {name, language, params}}. {@code params} lists, in
 * {{1}}, {{2}}… order, which class value fills each slot of the template body (see
 * {@link #VALUE_KEYS}). Values are sent positionally, so it works however the template's
 * variables were named in the builder.
 *
 * <p>No template picked for a message kind = no WhatsApp for it (logged, never an error): the
 * other channels still go out. Never throws.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveClassWhatsAppNotifier {

    /** The live-class messages that can go out on WhatsApp; also the keys under whatsappTemplates. */
    public enum Message { ON_REGISTRATION, ON_CREATE, BEFORE_LIVE, ON_LIVE }

    /** Values a template slot can be filled with (the admin's choice per {{n}}). */
    public static final List<String> VALUE_KEYS = List.of(
            "NAME", "SESSION_TITLE", "DATE", "TIME", "DATE_TIME", "ALL_TIMEZONE_TIMES", "LINK", "INSTITUTE_NAME", "PLACE");

    /** One person to message. The phone may be in any format; the link is their own way into the class. */
    public record Recipient(String userId, String phone, String name, String link) {
    }

    /** The template picked for one message kind. */
    /** {@code sender}: channel id of the WhatsApp number to send from, null for the default number. */
    record TemplateChoice(String name, String language, List<String> params, String sender) {
    }

    /**
     * A class held only in a room uses its own template, {@code <MESSAGE>_IN_PERSON}: an approved template
     * that says "join" cannot be reworded, and sending it for such a class would be wrong.
     */
    private static final String IN_PERSON_SUFFIX = "_IN_PERSON";
    private static final int MIN_PHONE_DIGITS = 7;
    /** Meta caps a body parameter well above this; keeps an odd value from failing the whole send. */
    private static final int MAX_PARAM_LENGTH = 900;
    private static final int ASYNC_THRESHOLD = 10;

    private final InstituteRepository instituteRepository;
    private final InstituteSettingService instituteSettingService;
    private final NotificationService notificationService;
    private final TimezoneSettingService timezoneSettingService;
    private final ObjectMapper objectMapper;
    private final ClassPlaceService classPlaceService;

    public void send(LiveSession session, SessionSchedule schedule, Message message, List<Recipient> recipients) {
        send(session, schedule, message, () -> recipients);
    }

    /**
     * As {@link #send(LiveSession, SessionSchedule, Message, List)}, building the recipients only
     * once a template is known to be picked — learner links cost a lookup per learner, wasted on
     * the (common) class that has WhatsApp ticked but no template chosen.
     */
    public void send(LiveSession session, SessionSchedule schedule, Message message,
                     Supplier<List<Recipient>> recipientsSupplier) {
        if (session == null || recipientsSupplier == null) {
            return;
        }
        try {
            Optional<Institute> institute = instituteRepository.findById(session.getInstituteId());
            if (institute.isEmpty()) {
                return;
            }
            ClassPlaceService.Place place = classPlaceService.placeOf(session.getDeliveryMode(), session.getVenueId(),
                    schedule == null ? null : schedule.getId());
            String templateKey = message.name() + (place.inPersonOnly() ? IN_PERSON_SUFFIX : "");
            Optional<TemplateChoice> choice = resolveTemplate(institute.get(), templateKey);
            if (choice.isEmpty()) {
                log.info("Live class {}: no WhatsApp template chosen for {}, skipping WhatsApp",
                        session.getId(), templateKey);
                return;
            }
            List<Recipient> recipients = recipientsSupplier.get();
            if (recipients == null || recipients.isEmpty()) {
                return;
            }
            boolean defaultsToIndia = PhoneCountryUtil.defaultsToIndia(institute.get().getCountry());
            Map<String, String> classValues = classValues(session, schedule, institute.get());
            classValues.put("PLACE", place.label());

            List<UnifiedSendRequest.Recipient> out = new ArrayList<>();
            Set<String> seenPhones = new HashSet<>();
            for (Recipient recipient : recipients) {
                String phone = PhoneCountryUtil.normalizePhone(recipient.phone(), defaultsToIndia);
                if (phone == null || phone.length() < MIN_PHONE_DIGITS || !seenPhones.add(phone)) {
                    continue;
                }
                Map<String, String> values = new HashMap<>(classValues);
                values.put("NAME", StringUtils.hasText(recipient.name()) ? recipient.name().trim() : "there");
                values.put("LINK", absoluteLink(recipient.link()));
                out.add(UnifiedSendRequest.Recipient.builder()
                        .phone(phone)
                        .userId(recipient.userId())
                        .name(recipient.name())
                        .variables(positionalVariables(choice.get().params(), values))
                        .build());
            }
            if (out.isEmpty()) {
                return;
            }
            notificationService.sendUnified(UnifiedSendRequest.builder()
                    .instituteId(session.getInstituteId())
                    .channel("WHATSAPP")
                    .templateName(choice.get().name())
                    .languageCode(choice.get().language())
                    .recipients(out)
                    .forceAsync(out.size() > ASYNC_THRESHOLD)
                    .options(UnifiedSendRequest.SendOptions.builder()
                            .source("LIVE_CLASS_" + message.name())
                            .sourceId(session.getId())
                            .whatsappSender(choice.get().sender())
                            .build())
                    .build());
        } catch (Exception e) {
            log.warn("Live class {}: WhatsApp {} failed: {}", session.getId(), message, e.getMessage(), e);
        }
    }

    /** The institute's template for this message kind, if one is picked. */
    Optional<TemplateChoice> resolveTemplate(Institute institute, String templateKey) {
        try {
            Object data = instituteSettingService.getSettingData(institute, SettingKeyEnums.LIVE_SESSION_SETTING.name());
            if (data == null) {
                return Optional.empty();
            }
            Map<?, ?> settings = objectMapper.convertValue(data, Map.class);
            Object templates = settings == null ? null : settings.get("whatsappTemplates");
            if (!(templates instanceof Map<?, ?> byMessage)) {
                return Optional.empty();
            }
            Object entry = byMessage.get(templateKey);
            if (!(entry instanceof Map<?, ?> template)) {
                return Optional.empty();
            }
            String name = template.get("name") == null ? null : String.valueOf(template.get("name")).trim();
            if (!StringUtils.hasText(name)) {
                return Optional.empty();
            }
            String language = template.get("language") == null ? "" : String.valueOf(template.get("language")).trim();
            List<String> params = new ArrayList<>();
            if (template.get("params") instanceof List<?> list) {
                for (Object param : list) {
                    params.add(param == null ? "" : String.valueOf(param));
                }
            }
            String sender = template.get("sender") == null ? null : String.valueOf(template.get("sender")).trim();
            return Optional.of(new TemplateChoice(name, StringUtils.hasText(language) ? language : "en", params,
                    StringUtils.hasText(sender) ? sender : null));
        } catch (Exception e) {
            log.warn("Unreadable live-class WhatsApp template setting for institute {}: {}",
                    institute.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    /** Values shared by every recipient of one send (everything except NAME and LINK). */
    private Map<String, String> classValues(LiveSession session, SessionSchedule schedule, Institute institute) {
        Map<String, String> values = new HashMap<>();
        values.put("SESSION_TITLE", StringUtils.hasText(session.getTitle()) ? session.getTitle() : "Live Class");
        values.put("INSTITUTE_NAME", institute.getInstituteName());
        if (schedule != null && schedule.getMeetingDate() != null && schedule.getStartTime() != null) {
            String date = new SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.ENGLISH).format(schedule.getMeetingDate());
            String time = new SimpleDateFormat("h:mm a", Locale.ENGLISH).format(schedule.getStartTime());
            values.put("DATE", date);
            values.put("TIME", time);
            values.put("DATE_TIME", date + " at " + time);
            values.put("ALL_TIMEZONE_TIMES", timezoneSettingService.createTimezoneDisplayString(
                    schedule.getMeetingDate(), schedule.getStartTime(), session.getInstituteId(), session.getTimezone()));
        }
        return values;
    }

    /** {"1": value of params[0], "2": value of params[1], …}, each made safe for a WhatsApp parameter. */
    static Map<String, String> positionalVariables(List<String> params, Map<String, String> values) {
        Map<String, String> variables = new LinkedHashMap<>();
        for (int i = 0; i < params.size(); i++) {
            variables.put(String.valueOf(i + 1), toWhatsAppParam(values.get(params.get(i))));
        }
        return variables;
    }

    /**
     * WhatsApp rejects a body parameter that is empty or contains new lines, tabs or more than
     * four spaces in a row, so HTML line breaks become " | ", tags are dropped and whitespace is
     * collapsed. An empty value becomes "-".
     */
    static String toWhatsAppParam(String raw) {
        if (raw == null) {
            return "-";
        }
        String text = raw.replaceAll("(?i)<br\\s*/?>", " | ")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replaceAll("\\s+", " ")
                .trim();
        if (text.isEmpty()) {
            return "-";
        }
        return text.length() > MAX_PARAM_LENGTH ? text.substring(0, MAX_PARAM_LENGTH) : text;
    }

    /** WhatsApp only makes a link tappable with its scheme; learner links are stored without one. */
    private static String absoluteLink(String link) {
        if (!StringUtils.hasText(link) || "#".equals(link.trim())) {
            return "-";
        }
        String value = link.trim();
        return value.startsWith("http://") || value.startsWith("https://") ? value : "https://" + value;
    }
}
