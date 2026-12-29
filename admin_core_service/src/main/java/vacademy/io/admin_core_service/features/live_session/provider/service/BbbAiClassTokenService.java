package vacademy.io.admin_core_service.features.live_session.provider.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The AI teacher inside a BBB meeting (bbb_config.ai_class). The "vacademy-ai-class" BBB plugin opens the
 * class screen of the learner app inside the meeting; nobody is signed in there, so each joiner is handed a
 * ticket for the one class, which ai_service checks (services/tutor/group/tokens.py, read_hosted_ticket).
 *
 * Two kinds: TEACHER = a person teaches and the AI teacher helps in the side panel; AI = the AI teacher gives
 * the class in the main area. Anything else = no AI in the meeting.
 *
 * The ticket is a plain HS256 JWT. Its key is HMAC(internal service token, "ai-class-hosted"), so a ticket is
 * neither a sign-in nor the service token, and can be made only here. It says whether its holder is staff:
 * that must be decided by the server and never taken from the role a browser asks for, because staff read
 * what learners write in private.
 *
 * Kill switch: bbb.plugins.ai-class.enabled=false (no plugin at create, no ticket at join).
 */
@Service
@Slf4j
public class BbbAiClassTokenService {

    public static final String CONFIG_KEY = "ai_class";
    public static final String MODE_TEACHER = "TEACHER";
    public static final String MODE_AI = "AI";

    static final String AUDIENCE = "ai-class-hosted";
    static final long TTL_SECONDS = 12 * 60 * 60L;
    /** The learner app's page for a class inside a meeting. */
    static final String PAGE_PATH = "/ai-class-meet";
    private static final int NAME_MAX = 120;
    private static final String HMAC_ALGO = "HmacSHA256";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String secret;
    private final boolean enabled;
    private final String pageBase;
    private final Clock clock;
    private final AtomicBoolean warnedBlank = new AtomicBoolean(false);

    @Autowired
    public BbbAiClassTokenService(
            @Value("${internal.service.token:${ai.service.internal.token:}}") String secret,
            @Value("${bbb.plugins.ai-class.enabled:true}") boolean enabled,
            @Value("${bbb.ai-class.page-base-url:${default.learner.portal.url:https://learner.vacademy.io}}") String pageBase) {
        this(secret, enabled, pageBase, Clock.systemUTC());
    }

    BbbAiClassTokenService(String secret, boolean enabled, String pageBase, Clock clock) {
        this.secret = secret;
        this.enabled = enabled;
        this.pageBase = pageBase == null ? "" : pageBase.trim().replaceAll("/+$", "");
        this.clock = clock;
    }

    /** TEACHER, AI, or null when the class has no AI in it. */
    public static String modeOf(Map<String, Object> bbbConfig) {
        Object raw = bbbConfig == null ? null : bbbConfig.get(CONFIG_KEY);
        String mode = raw == null ? "" : String.valueOf(raw).trim().toUpperCase(Locale.ROOT);
        return MODE_TEACHER.equals(mode) || MODE_AI.equals(mode) ? mode : null;
    }

    /**
     * A form that says nothing about the AI teacher leaves what the class has; "OFF" takes her out. (The admin
     * app sends one of the three; a page of it opened before she came sends none.)
     */
    public static void keepStoredChoice(LiveSessionStep1RequestDTO.BbbConfigDTO incoming, String storedBbbConfigJson) {
        if (incoming.getAiClass() != null || isBlank(storedBbbConfigJson)) {
            return;
        }
        try {
            incoming.setAiClass(modeOf(JSON.readValue(storedBbbConfigJson, new TypeReference<Map<String, Object>>() {
            })));
        } catch (Exception e) {
            log.warn("[BBB] stored meeting settings could not be read: {}", e.getMessage());
        }
    }

    /** The AI teacher gives the class: learners listen (they type, or speak to her in the class screen). */
    public static boolean aiTeaches(Map<String, Object> bbbConfig) {
        return MODE_AI.equals(modeOf(bbbConfig));
    }

    /**
     * What the join link carries for the plugin; empty when the class has no AI or the feature is off.
     *
     * @param scheduleId the class whose meeting this is (for a date moved into another class's room: that class)
     * @param staff      this person is staff of the institute, as the server knows it
     */
    public Map<String, String> joinParams(Map<String, Object> bbbConfig, String scheduleId, String instituteId,
            String userId, String name, boolean staff) {
        String mode = modeOf(bbbConfig);
        if (mode == null || !enabled || isBlank(scheduleId) || isBlank(instituteId) || isBlank(userId)
                || !pageBase.startsWith("https://")) {
            return Map.of();
        }
        String ticket = mint(scheduleId, instituteId, userId, name, staff);
        if (ticket == null) {
            return Map.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("userdata-vacademy_ai_class", ticket);
        params.put("userdata-vacademy_ai_class_mode", mode.toLowerCase(Locale.ROOT));
        params.put("userdata-vacademy_ai_class_url", pageBase + PAGE_PATH + "?c=" + scheduleId);
        return params;
    }

    String mint(String scheduleId, String instituteId, String userId, String name, boolean staff) {
        if (isBlank(secret)) {
            if (warnedBlank.compareAndSet(false, true)) {
                log.warn("[BBB] AI in meetings disabled: no internal.service.token configured");
            }
            return null;
        }
        try {
            long now = clock.instant().getEpochSecond();
            return sign(secret, scheduleId, instituteId, userId, name, staff, now, now + TTL_SECONDS);
        } catch (Exception e) {
            // The class goes on without the AI rather than nobody getting in.
            log.warn("[BBB] AI class ticket could not be made for scheduleId={}: {}", scheduleId, e.getMessage());
            return null;
        }
    }

    static String sign(String secret, String scheduleId, String instituteId, String userId, String name,
            boolean staff, long issuedAt, long expiresAt) {
        try {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("aud", AUDIENCE);
            claims.put("sub", userId);
            claims.put("cls", scheduleId);
            claims.put("ins", instituteId);
            claims.put("role", staff ? "staff" : "learner");
            claims.put("name", shortName(name));
            claims.put("iat", issuedAt);
            claims.put("exp", expiresAt);
            String signed = B64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                    + "." + B64.encodeToString(JSON.writeValueAsBytes(claims));
            byte[] key = hmac(secret.getBytes(StandardCharsets.UTF_8), AUDIENCE);
            return signed + "." + B64.encodeToString(hmac(key, signed));
        } catch (Exception e) {
            throw new IllegalStateException("ticket not signed", e);
        }
    }

    private static String shortName(String name) {
        String n = name == null ? "" : name.trim();
        if (n.length() <= NAME_MAX) {
            return n;
        }
        // Never half of a two-part character.
        return n.substring(0, Character.isHighSurrogate(n.charAt(NAME_MAX - 1)) ? NAME_MAX - 1 : NAME_MAX);
    }

    private static byte[] hmac(byte[] key, String data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALGO);
        mac.init(new SecretKeySpec(key, HMAC_ALGO));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
