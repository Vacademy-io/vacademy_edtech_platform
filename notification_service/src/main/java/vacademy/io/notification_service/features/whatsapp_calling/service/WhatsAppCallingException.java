package vacademy.io.notification_service.features.whatsapp_calling.service;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * A calling request that Meta, or our own checks, refused. {@code code} is Meta's error code
 * (138006 "no call permission", 138015 "messaging limit too low", ...) or one of our own
 * (CALLING_NOT_AVAILABLE) so the dashboard can say something useful instead of a bare 502.
 */
@Getter
public class WhatsAppCallingException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public WhatsAppCallingException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
