package vacademy.io.auth_service.feature.second_step.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.auth_service.feature.notification.dto.PlatformEmail;
import vacademy.io.auth_service.feature.notification.service.NotificationService;

/** Mails a support member's code, off the request's thread, from the platform's own sender. */
@Component
public class SupportSignInMailer {

    private static final Logger log = LoggerFactory.getLogger(SupportSignInMailer.class);

    static final String SUBJECT = "Your support sign-in code";

    private final NotificationService notificationService;

    public SupportSignInMailer(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    /**
     * Does nothing without an address: the caller queues this for every typed address alike, so its
     * answer takes the same time whether or not the address is on the list.
     *
     * @param accountHint the masked e-mail of the account being opened, or null
     */
    @Async
    public void send(String address, String accountHint, String code, String targetUserId, String devTag) {
        if (address == null) {
            return;
        }
        try {
            String outcome = notificationService.sendPlatformEmail(
                    new PlatformEmail(address, SUBJECT, body(accountHint, code), "auth-service", false));
            if (!"SENT".equals(outcome)) {
                log.warn("TWO_STEP_SUPPORT_CODE_NOT_SENT user={} dev={} outcome={}", targetUserId, devTag, outcome);
            }
        } catch (RuntimeException e) {
            log.warn("TWO_STEP_SUPPORT_CODE_NOT_SENT user={} dev={} error={}", targetUserId, devTag,
                    e.getClass().getSimpleName());
        }
    }

    /** The code comes after the first sentence, so no shortened copy of the text shows it. */
    static String body(String accountHint, String code) {
        String account = accountHint == null ? "" : " (" + HtmlUtils.htmlEscape(accountHint) + ")";
        return "<p>Someone, hopefully you, is signing in to a staff account" + account + " with support sign-in.</p>"
                + "<p>Code: <strong>" + code.substring(0, 4) + " " + code.substring(4) + "</strong></p>"
                + "<p>It works once, for up to 10 minutes, and only in the browser that asked for it.</p>"
                + "<p>If this was not you, someone knows that account's password: tell the platform owner now. "
                + "Never read this code out to anyone.</p>";
    }
}
