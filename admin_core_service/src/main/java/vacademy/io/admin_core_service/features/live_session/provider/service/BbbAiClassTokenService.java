package vacademy.io.admin_core_service.features.live_session.provider.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep1RequestDTO;
import vacademy.io.admin_core_service.features.live_session.provider.manager.BbbHostView;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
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
 * what learners write in private. It also says when nobody checked who the holder is (a visitor of an open
 * class), and from whom the meeting keeps learners' names.
 *
 * Kill switch: bbb.plugins.ai-class.enabled=false (no plugin at create, no ticket at join).
 */
@Service
@Slf4j
public class BbbAiClassTokenService {

    public static final String CONFIG_KEY = "ai_class";
    public static final String MODE_TEACHER = "TEACHER";
    public static final String MODE_AI = "AI";
    /** For a class that had her and must not any more. */
    public static final String MODE_OFF = "OFF";

    /** Learners' names are kept from each other. */
    public static final String FROM_CLASS = "class";
    /** ... or from whoever hosts the meeting. */
    public static final String FROM_STAFF = "staff";

    private static final String PARAM_TICKET = "userdata-vacademy_ai_class";
    private static final String PARAM_MODE = "userdata-vacademy_ai_class_mode";
    private static final String PARAM_URL = "userdata-vacademy_ai_class_url";

    static final String AUDIENCE = "ai-class-hosted";
    static final long TTL_SECONDS = 12 * 60 * 60L;
    /** The learner app's page for a class inside a meeting. */
    static final String PAGE_PATH = "/ai-class-meet";
    private static final int NAME_MAX = 120;
    private static final String HMAC_ALGO = "HmacSHA256";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Who comes into the meeting.
     *
     * @param staff staff of the institute who join to run the class, as the server knows them
     * @param guest a visitor of an open class: they only said who they are, nobody checked it
     */
    public record Joiner(String userId, String name, boolean staff, boolean guest) {
    }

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

    /** The join link brings somebody into a class the AI teacher gives: what she shows is on the main stage. */
    public static boolean aiOnStage(Map<String, String> joinParams) {
        return joinParams != null && MODE_AI.toLowerCase(Locale.ROOT).equals(joinParams.get(PARAM_MODE));
    }

    /**
     * A class that is not a Vacademy Meet meeting any more has no AI teacher in one: the stored settings with
     * that one choice taken out, and everything else as it was. The same text when there is nothing to change.
     */
    public static String withoutAi(String storedBbbConfigJson) {
        if (isBlank(storedBbbConfigJson)) {
            return storedBbbConfigJson;
        }
        try {
            Map<String, Object> config = JSON.readValue(storedBbbConfigJson, new TypeReference<LinkedHashMap<String, Object>>() {
            });
            if (modeOf(config) == null) {
                return storedBbbConfigJson;
            }
            config.put(CONFIG_KEY, MODE_OFF);
            return JSON.writeValueAsString(config);
        } catch (Exception e) {
            log.warn("[BBB] stored meeting settings could not be read: {}", e.getMessage());
            return storedBbbConfigJson;
        }
    }

    /**
     * From whom this meeting keeps learners' names, so that the AI class beside it does the same:
     * {@link #FROM_CLASS} when it was set up so that participants cannot see who else is there, {@link #FROM_STAFF}
     * when the host cannot see them either ({@link BbbHostView}). Where a date is held in another class's room, either
     * class's wish counts. A class the AI teacher gives never has a list of who is there; that alone does not take the
     * first names off her score list, which has them on our own class screen as well.
     *
     * @param room the settings of the class whose meeting it is
     * @param own  the settings of the class this person opened (the same one, almost always)
     */
    public static List<String> namesKeptFrom(Map<String, Object> room, Map<String, Object> own, String instituteSettingJson) {
        List<String> from = new ArrayList<>(2);
        if (Boolean.TRUE.equals(room.get("hide_user_list")) || Boolean.TRUE.equals(own.get("hide_user_list"))) {
            from.add(FROM_CLASS);
        }
        if (!BbbHostView.resolve(BbbHostView.stricterOf(room, own), instituteSettingJson).showParticipantList()) {
            from.add(FROM_STAFF);
        }
        return from;
    }

    /**
     * What the join link carries for the plugin; empty when the class has no AI or the feature is off.
     *
     * @param scheduleId    the class whose meeting this is (for a date moved into another class's room: that class)
     * @param namesKeptFrom {@link #namesKeptFrom}
     */
    public Map<String, String> joinParams(Map<String, Object> bbbConfig, String scheduleId, String instituteId,
            Joiner who, List<String> namesKeptFrom) {
        String mode = modeOf(bbbConfig);
        if (mode == null || !enabled || isBlank(scheduleId) || isBlank(instituteId) || who == null || isBlank(who.userId())
                || !pageBase.startsWith("https://")) {
            return Map.of();
        }
        String ticket = mint(scheduleId, instituteId, who, namesKeptFrom);
        if (ticket == null) {
            return Map.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put(PARAM_TICKET, ticket);
        params.put(PARAM_MODE, mode.toLowerCase(Locale.ROOT));
        params.put(PARAM_URL, pageBase + PAGE_PATH + "?c=" + scheduleId);
        return params;
    }

    String mint(String scheduleId, String instituteId, Joiner who, List<String> namesKeptFrom) {
        if (isBlank(secret)) {
            if (warnedBlank.compareAndSet(false, true)) {
                log.warn("[BBB] AI in meetings disabled: no internal.service.token configured");
            }
            return null;
        }
        try {
            long now = clock.instant().getEpochSecond();
            return sign(secret, scheduleId, instituteId, who, namesKeptFrom, now, now + TTL_SECONDS);
        } catch (Exception e) {
            // The class goes on without the AI rather than nobody getting in.
            log.warn("[BBB] AI class ticket could not be made for scheduleId={}: {}", scheduleId, e.getMessage());
            return null;
        }
    }

    static String sign(String secret, String scheduleId, String instituteId, Joiner who, List<String> namesKeptFrom,
            long issuedAt, long expiresAt) {
        try {
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("aud", AUDIENCE);
            claims.put("sub", who.userId());
            claims.put("cls", scheduleId);
            claims.put("ins", instituteId);
            claims.put("role", who.staff() ? "staff" : "learner");
            claims.put("name", shortName(who.name()));
            if (who.guest()) {
                claims.put("guest", true);
            }
            if (namesKeptFrom != null && !namesKeptFrom.isEmpty()) {
                claims.put("hide", namesKeptFrom);
            }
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
