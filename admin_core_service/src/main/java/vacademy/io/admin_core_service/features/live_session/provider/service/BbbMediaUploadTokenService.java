package vacademy.io.admin_core_service.features.live_session.provider.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import vacademy.io.common.auth.util.ServiceTokens;

import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Signs and verifies the two tokens behind the BBB "vacademy-media-upload" plugin
 * (upload an MP3/MP4 from the "Share an external video" popup).
 *
 * <ul>
 * <li><b>Join token</b>: added to a moderator's BBB join URL as
 * userdata-vacademy_media_upload. The plugin sends it with every upload request;
 * it is the only credential those endpoints accept.</li>
 * <li><b>Ticket</b>: issued with each upload URL and required to turn that upload
 * into a public link. It stops a join token from publishing any other file id.</li>
 * </ul>
 *
 * Format: {@code <prefix>.<b64url(meetingId:subject:expEpochSeconds)>.<b64url(HMAC_SHA256)>}.
 * The prefix differs per token type (and from the activeness token), so one kind
 * never verifies as another even though they may share a secret.
 *
 * On for every institute by default: bbb.plugins.media-upload.institute-ids is "*".
 * Set it to a comma list of institute ids to limit it, or to "off" to switch it off
 * everywhere (an empty value also means off), including for meetings already running.
 */
@Service
@Slf4j
public class BbbMediaUploadTokenService {

    static final String JOIN_PREFIX = "mu1";
    static final String TICKET_PREFIX = "mt1";
    static final long JOIN_TTL_SECONDS = 24 * 60 * 60L;
    static final long TICKET_TTL_SECONDS = 2 * 60 * 60L;
    private static final String HMAC_ALGO = "HmacSHA256";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_DEC = Base64.getUrlDecoder();

    private final String secret;

    /** Further accepted values while the token is being changed; blank = none. */
    @Value("${INTERNAL_SERVICE_TOKEN_ACCEPT:}")
    private String acceptedTokens = "";
    private final Set<String> instituteIds;
    private final Clock clock;

    /** Verified contents: subject is the user id (join token) or the file id (ticket). */
    public record Claims(String meetingId, String subject) {
    }

    @Autowired
    public BbbMediaUploadTokenService(
            @Value("${bbb.media-upload.token-secret:${internal.service.token:${ai.service.internal.token:}}}") String secret,
            @Value("${bbb.plugins.media-upload.institute-ids:*}") String instituteIds) {
        this(secret, instituteIds, Clock.systemUTC());
    }

    public BbbMediaUploadTokenService(String secret, String instituteIds, Clock clock) {
        this.secret = secret;
        this.instituteIds = instituteIds == null ? Set.of()
                : Arrays.stream(instituteIds.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
        this.clock = clock;
    }

    /** True when the feature is not switched off and a signing secret exists. */
    public boolean isConfigured() {
        return !instituteIds.isEmpty() && !isBlank(secret);
    }

    public boolean isEnabledFor(String instituteId) {
        return isConfigured()
                && (instituteIds.contains("*") || (instituteId != null && instituteIds.contains(instituteId)));
    }

    public String mintJoinToken(String meetingId, String userId) {
        return mint(JOIN_PREFIX, meetingId, userId, JOIN_TTL_SECONDS);
    }

    public Optional<Claims> verifyJoinToken(String token) {
        return verify(JOIN_PREFIX, token);
    }

    public String mintTicket(String meetingId, String fileId) {
        return mint(TICKET_PREFIX, meetingId, fileId, TICKET_TTL_SECONDS);
    }

    public Optional<Claims> verifyTicket(String ticket) {
        return verify(TICKET_PREFIX, ticket);
    }

    private String mint(String prefix, String meetingId, String subject, long ttlSeconds) {
        if (!isConfigured() || isBlank(meetingId) || isBlank(subject)) {
            return null;
        }
        long exp = clock.instant().getEpochSecond() + ttlSeconds;
        String signed = prefix + "." + B64.encodeToString(
                (meetingId + ":" + subject + ":" + exp).getBytes(StandardCharsets.UTF_8));
        byte[] sig = hmac(signed);
        return sig == null ? null : signed + "." + B64.encodeToString(sig);
    }

    /** Never throws: anything malformed, tampered, expired or of the other type is empty. */
    private Optional<Claims> verify(String prefix, String token) {
        try {
            if (!isConfigured() || isBlank(token) || token.length() > 1024) {
                return Optional.empty();
            }
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3 || !prefix.equals(parts[0]) || parts[1].isEmpty() || parts[2].isEmpty()) {
                return Optional.empty();
            }
            if (!signedByUs(prefix + "." + parts[1], B64_DEC.decode(parts[2]))) {
                return Optional.empty();
            }
            String payload = new String(B64_DEC.decode(parts[1]), StandardCharsets.UTF_8);
            int lastColon = payload.lastIndexOf(':');
            int midColon = lastColon > 0 ? payload.lastIndexOf(':', lastColon - 1) : -1;
            if (midColon <= 0) {
                return Optional.empty();
            }
            String meetingId = payload.substring(0, midColon);
            String subject = payload.substring(midColon + 1, lastColon);
            long exp = Long.parseLong(payload.substring(lastColon + 1));
            if (isBlank(meetingId) || isBlank(subject) || clock.instant().getEpochSecond() > exp) {
                return Optional.empty();
            }
            return Optional.of(new Claims(meetingId, subject));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** Links handed out before the service token changed stay good until they expire. */
    private boolean signedByUs(String data, byte[] given) {
        boolean ok = false;
        int slot = -1;
        List<String> keys = Stream.concat(Stream.of(secret), ServiceTokens.extras(acceptedTokens).stream()).toList();
        for (int i = 0; i < keys.size(); i++) {
            byte[] expected = hmac(data, keys.get(i));
            boolean hit = expected != null && MessageDigest.isEqual(expected, given);
            if (hit && !ok) {
                slot = i;
            }
            ok |= hit;
        }
        if (slot > 0) {
            ServiceTokens.noteListedValue("bbb-media-upload-link", slot);
        }
        return ok;
    }

    private byte[] hmac(String data) {
        return hmac(data, secret);
    }

    private byte[] hmac(String data, String key) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_ALGO));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("[BBB] Media upload token HMAC failed: {}", e.getMessage());
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
