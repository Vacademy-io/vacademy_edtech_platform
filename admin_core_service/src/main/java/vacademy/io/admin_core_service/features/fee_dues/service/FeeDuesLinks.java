package vacademy.io.admin_core_service.features.fee_dues.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.VacademyException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The "pay all my dues" link: {@code <learner portal>/pay/dues/<ref>?instituteId=…}. Opens without
 * a login, like an invoice payment link, so the reference is signed: the learner's id, an expiry
 * and an HMAC under a key of its own (an invoice link can never be used here, nor this one there).
 */
@Component
public class FeeDuesLinks {

    private static final Duration VALID = Duration.ofDays(45);
    private static final String UUID_PATTERN = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern SIGNED = Pattern.compile("(" + UUID_PATTERN + ")-([0-9a-z]{1,10})-([0-9a-f]{32})");

    private final byte[] key;
    private final String defaultPortal;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public FeeDuesLinks(@Value("${default.learner.portal.url:https://learner.vacademy.io}") String defaultPortal) {
        this(hmac(JwtService.signingKey().getEncoded(), "fee-dues-link-key"), defaultPortal, Clock.systemUTC());
    }

    FeeDuesLinks(byte[] key, String defaultPortal, Clock clock) {
        this.key = key;
        this.defaultPortal = defaultPortal;
        this.clock = clock;
    }

    /** The full link for a learner, or null without a user id. */
    public String payAllLink(String learnerPortal, String userId, String instituteId) {
        if (!StringUtils.hasText(userId)) return null;
        String base = StringUtils.hasText(learnerPortal) ? learnerPortal.trim() : defaultPortal;
        if (!base.startsWith("http")) base = "https://" + base;
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/pay/dues/" + sign(userId) + "?instituteId=" + instituteId;
    }

    public String sign(String userId) {
        String expiry = Long.toString(clock.instant().plus(VALID).getEpochSecond(), 36);
        return userId + "-" + expiry + "-" + signature(userId, expiry);
    }

    /** The learner a reference stands for; refuses one that is changed or expired. */
    public String open(String reference) {
        Matcher m = SIGNED.matcher(reference == null ? "" : reference.trim());
        if (!m.matches()) throw notFound();
        String userId = m.group(1);
        if (!MessageDigest.isEqual(signature(userId, m.group(2)).getBytes(StandardCharsets.US_ASCII),
                m.group(3).getBytes(StandardCharsets.US_ASCII))) {
            throw notFound();
        }
        if (clock.instant().getEpochSecond() > Long.parseLong(m.group(2), 36)) {
            throw new VacademyException(HttpStatus.GONE, "This payment link has expired. Please ask for a new one.");
        }
        return userId;
    }

    private String signature(String userId, String expiry) {
        return HexFormat.of().formatHex(hmac(key, "fee-dues:" + userId + ":" + expiry), 0, 16);
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign a payment link", e);
        }
    }

    private static VacademyException notFound() {
        return new VacademyException(HttpStatus.NOT_FOUND, "Payment link not found");
    }
}
