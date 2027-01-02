package vacademy.io.admin_core_service.features.notification.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.notification.entity.NotificationEventConfig;
import vacademy.io.admin_core_service.features.notification.enums.NotificationEventType;
import vacademy.io.admin_core_service.features.notification.enums.NotificationTemplateType;

import java.util.Locale;
import java.util.Set;

/**
 * {@code credential-mails.text} (env CREDENTIAL_MAILS_TEXT): what the message history keeps of
 * the e-mails of two events, {@link NotificationEventType#LEARNER_CREDENTIALS_SHARED} and
 * {@link NotificationEventType#GUARDIAN_ACCOUNT_CREATED}.
 * <ul>
 *   <li>{@code keep} (default, and any other value): the e-mail is sent like every other event
 *       e-mail and its text is kept.</li>
 *   <li>{@code drop}: the e-mail is sent with the {@code confidential} option of the unified
 *       send, so notification-service stores a note in place of its text.</li>
 * </ul>
 * Everything else is sent the same way with either value: the other mails that can carry a login
 * (the enquiry, application and admission mails and the partner welcome mail), and the WhatsApp
 * messages of the two events, as the option exists for e-mail only.
 */
@Slf4j
@Component
public class CredentialMailText {

    /** The events whose e-mails this setting covers. */
    private static final Set<NotificationEventType> COVERED_EVENTS = Set.of(
            NotificationEventType.LEARNER_CREDENTIALS_SHARED, NotificationEventType.GUARDIAN_ACCOUNT_CREATED);

    private final boolean drop;

    public CredentialMailText(@Value("${credential-mails.text:keep}") String value) {
        this.drop = "drop".equals(value == null ? "" : value.trim().toLowerCase(Locale.ROOT));
        log.info("credential-mails.text={}", drop ? "drop" : "keep");
    }

    /** Whether the message this binding sends goes out as confidential, without its text being kept. */
    public boolean dropsTextOf(NotificationEventConfig config) {
        return drop && config != null && config.getTemplateType() == NotificationTemplateType.EMAIL
                && config.getEventName() != null && COVERED_EVENTS.contains(config.getEventName());
    }
}
