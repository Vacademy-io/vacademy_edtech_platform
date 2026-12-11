package vacademy.io.auth_service.feature.user.service;

import vacademy.io.common.auth.service.JwtService;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

/**
 * The session id shown in the device-limit popup, in the form only we can make:
 * {@code <session id>.<expiry, epoch seconds>.<HMAC>}. The popup opens before the learner has a
 * token, and only for someone who has just proved who they are, so holding a ticket is what
 * allows ending that session. Clients send it back as they got it.
 */
final class SessionTicket {

    static final Duration VALID_FOR = Duration.ofMinutes(30);

    private SessionTicket() {
    }

    static String of(String sessionId, Instant now) {
        String body = sessionId + "." + now.plus(VALID_FOR).getEpochSecond();
        return body + "." + sign(body);
    }

    /** The session id, when the ticket is ours and still valid. */
    static Optional<String> open(String ticket, Instant now) {
        String[] parts = ticket == null ? new String[0] : ticket.split("\\.", -1);
        if (parts.length != 3 || !MessageDigest.isEqual(
                sign(parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8), parts[2].getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        return Long.parseLong(parts[1]) >= now.getEpochSecond() ? Optional.of(parts[0]) : Optional.empty();
    }

    private static String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(JwtService.signingKey().getEncoded(), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(("session-ticket:" + body).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 not available", e);
        }
    }
}
