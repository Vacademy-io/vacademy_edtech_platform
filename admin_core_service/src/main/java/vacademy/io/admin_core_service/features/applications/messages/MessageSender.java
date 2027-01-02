package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendResponse;
import vacademy.io.admin_core_service.features.notification.dto.WhatsappRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;

import java.util.List;
import java.util.Map;

/** Sends one filled-in message: by WhatsApp when it can, otherwise by email. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageSender {

    static final String WHATSAPP = "WHATSAPP";
    static final String EMAIL = "EMAIL";

    private final NotificationService notifications;
    private final MessageWhatsApp whatsApp;

    record Contact(String phone, String email) {
        boolean hasPhone() {
            return digits().length() >= 8;
        }

        boolean hasEmail() {
            return email != null && email.indexOf('@') > 0;
        }

        String digits() {
            return phone == null ? "" : phone.replaceAll("\\D", "");
        }
    }

    /** Channel is null when there was no way to reach them. */
    record Result(String channel, boolean sent, String error) {
    }

    Result send(Message message, String language, Contact to, Map<String, String> values) {
        Result result = new Result(null, false, "No approved WhatsApp message and no email address");
        if (message.isByWhatsapp() && to.hasPhone()) {
            MessageWhatsApp.Wording wording = whatsApp.ready(message, language);
            if (wording != null) result = byWhatsApp(message, wording, language, to, values);
        }
        if (!result.sent() && message.isByEmail() && to.hasEmail()) result = byEmail(message, to, values);
        return result;
    }

    Result byWhatsApp(Message message, MessageWhatsApp.Wording wording, String language, Contact to, Map<String, String> values) {
        Map<String, String> used = new java.util.HashMap<>();
        // WhatsApp refuses an empty part and line breaks inside one.
        wording.blanks().forEach(b -> {
            String value = values.getOrDefault(b, "").replaceAll("\\s+", " ").trim();
            used.put(b, value.isEmpty() ? "-" : value);
        });
        WhatsappRequest request = new WhatsappRequest();
        request.setTemplateName(wording.name());
        request.setLanguageCode(language);
        request.setUserDetails(List.of(Map.of(to.digits(), used)));
        return result(WHATSAPP, () -> notifications.sendWhatsappViaUnified(request, message.getInstituteId()));
    }

    Result byEmail(Message message, Contact to, Map<String, String> values) {
        String type = message.getMoment() == Moment.INVITE ? "PROMOTIONAL_EMAIL" : "UTILITY_EMAIL";
        return result(EMAIL, () -> notifications.sendHtmlEmailViaUnified(to.email().trim(), MessageTexts.fill(message.getSubject(), values),
                MessageTexts.html(message.getBody(), values), message.getInstituteId(), null, null, type, "admission-message"));
    }

    private Result result(String channel, java.util.function.Supplier<UnifiedSendResponse> call) {
        try {
            UnifiedSendResponse answer = call.get();
            List<UnifiedSendResponse.RecipientResult> results = answer == null ? null : answer.getResults();
            UnifiedSendResponse.RecipientResult one = results == null || results.isEmpty() ? null : results.get(0);
            // A queued send answers without a result per person.
            boolean sent = one != null ? one.isSuccess() : answer != null && answer.getFailed() == 0 && !"FAILED".equals(answer.getStatus());
            String error = sent ? null : one != null && StringUtils.hasText(one.getError()) ? one.getError() : "Not accepted";
            return new Result(channel, sent, error);
        } catch (RuntimeException e) {
            log.warn("admission_messages.send_failed channel={}: {}", channel, e.getClass().getSimpleName());
            return new Result(channel, false, "Could not be sent");
        }
    }
}
