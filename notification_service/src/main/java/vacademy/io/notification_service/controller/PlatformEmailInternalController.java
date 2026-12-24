package vacademy.io.notification_service.controller;

import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.notification_service.dto.PlatformEmailRequest;
import vacademy.io.notification_service.service.EmailService;

import java.util.Map;

/**
 * Mail that belongs to no institute (a code for the platform's own team, a notice about an
 * account): it goes out from the platform's sender. For our own services only, like every
 * internal route.
 */
@RestController
@RequestMapping("/notification-service/internal/v1")
public class PlatformEmailInternalController {

    private final EmailService emailService;

    public PlatformEmailInternalController(EmailService emailService) {
        this.emailService = emailService;
    }

    /** Answers what happened to the mail, for example {"outcome":"SENT"}. */
    @PostMapping("/send-platform-email")
    public Map<String, String> send(@RequestBody PlatformEmailRequest request) {
        if (!StringUtils.hasText(request.to()) || !StringUtils.hasText(request.subject())
                || !StringUtils.hasText(request.body())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "to, subject and body are required");
        }
        EmailService.SendOutcome outcome = emailService.sendHtmlEmail(request.to().trim(), request.subject(),
                request.source(), request.body(), null, null, null, null, null, null, null, null);
        return Map.of("outcome", outcome.name());
    }
}
