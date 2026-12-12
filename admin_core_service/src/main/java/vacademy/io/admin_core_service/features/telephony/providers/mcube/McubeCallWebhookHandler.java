package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.enums.CallStatus;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.spi.CallWebhookHandler;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundEnvelope;
import vacademy.io.admin_core_service.features.telephony.spi.dto.NormalizedCallEvent;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderSecrets;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Parses MCUBE's call event (both the per-call {@code refurl} callback and the
 * account-wide On Call / On Hangup push carry the same fields):
 *
 * <pre>
 * starttime, endtime  "2023-10-12 11:49:57" (IST)
 * callid              MCUBE's call id
 * emp_phone           agent number      callto  customer number
 * clicktocalldid      MCUBE number      direction  inbound | outbound
 * dialstatus          ANSWER | CANCEL | Executive Busy | Busy | NoAnswer
 * filename            recording URL     answeredtime  "00:00:04"
 * disconnectedby      Customer | Agent  groupname, agentname
 * </pre>
 *
 * The docs give no content type, so fields are read from a JSON body first, then from
 * form/query params. Every payload is logged (minus the secret) until a live call has
 * confirmed the shape.
 *
 * <p>Assumptions to confirm on the first live call: times are IST; an event without
 * {@code endtime} is the On Call event (call in progress); {@code answeredtime} is the
 * talk time.
 */
@Component
public class McubeCallWebhookHandler implements CallWebhookHandler {

    private static final Logger log = LoggerFactory.getLogger(McubeCallWebhookHandler.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public String providerType() {
        return ProviderType.MCUBE;
    }

    /**
     * Per-call callbacks carry {@code ?corr=<row id>} (an unguessable UUID the controller
     * has already matched to a real MCUBE row) and are accepted like Exotel's open mode.
     * Anything else must present the institute's webhook secret as {@code ?key=}.
     */
    @Override
    public boolean verify(InboundEnvelope env, ProviderSecrets secrets) {
        String stored = secrets == null ? null : secrets.secret(McubeProviderDescriptor.WEBHOOK_SECRET);
        String presented = env.param("key");
        if (stored != null && !stored.isBlank() && presented != null
                && MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
                        stored.getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        String corr = env.param("corr");
        return corr != null && !corr.isBlank();
    }

    @Override
    public NormalizedCallEvent parse(InboundEnvelope env) {
        return toEvent(fields(env), env.param("corr"), env.getRawBody());
    }

    /** All MCUBE fields from the request: params first, JSON body on top. Secrets dropped. */
    public static Map<String, String> fields(InboundEnvelope env) {
        Map<String, String> f = new LinkedHashMap<>();
        if (env.getParams() != null) f.putAll(env.getParams());
        JsonNode json = env.json();
        if (json != null && json.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = json.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (!e.getValue().isNull()) f.put(e.getKey(), e.getValue().asText());
            }
        }
        f.remove("key");
        f.remove("token");
        log.info("MCUBE event: {}", f);
        return f;
    }

    public static NormalizedCallEvent toEvent(Map<String, String> f, String corrParam, String raw) {
        String dial = get(f, "dialstatus");
        Timestamp start = ts(get(f, "starttime"));
        Timestamp end = ts(get(f, "endtime"));
        String recording = get(f, "filename");
        boolean ended = end != null || (recording != null && recording.startsWith("http"));

        CallStatus status = ended ? terminal(dial) : live(dial);

        Integer talk = hms(get(f, "answeredtime"));
        Integer duration = null;
        Timestamp answer = null;
        if (ended && status == CallStatus.COMPLETED) {
            if (talk != null && talk > 0) {
                duration = talk;
            } else if (start != null && end != null) {
                long s = (end.getTime() - start.getTime()) / 1000L;
                if (s > 0 && s < 24 * 3600) duration = (int) s;
            }
            if (end != null && duration != null) answer = new Timestamp(end.getTime() - duration * 1000L);
        }

        String corr = corrParam != null && !corrParam.isBlank() ? corrParam : get(f, "refid");
        String raw2 = raw != null && !raw.isBlank() ? raw : f.toString();
        return NormalizedCallEvent.builder()
                .correlationId(corr)
                .providerCallId(get(f, "callid"))
                .status(status)
                .startTime(start)
                .answerTime(answer)
                .endTime(end)
                .durationSeconds(duration)
                .recordingUrl(ended && recording != null && recording.startsWith("http") ? recording : null)
                .terminationReason(ended ? reason(status, dial, get(f, "disconnectedby")) : null)
                .rawPayload(raw2)
                .build();
    }

    /** On Call: the call is live. A blank or ANSWER status means connected. */
    static CallStatus live(String dial) {
        String d = norm(dial);
        if (d.isEmpty() || d.contains("answer")) return CallStatus.IN_PROGRESS;
        return CallStatus.COUNSELLOR_RINGING;
    }

    /** On Hangup: the final outcome. */
    static CallStatus terminal(String dial) {
        String d = norm(dial);
        if (d.equals("answer") || d.equals("answered")) return CallStatus.COMPLETED;
        if (d.contains("cancel")) return CallStatus.CANCELLED;
        if (d.contains("busy")) return CallStatus.BUSY;           // "Busy" and "Executive Busy"
        if (d.contains("noanswer") || d.contains("no answer") || d.contains("no-answer")) {
            return CallStatus.NO_ANSWER;
        }
        if (d.contains("answer")) return CallStatus.COMPLETED;
        return CallStatus.FAILED;
    }

    private static String reason(CallStatus status, String dial, String disconnectedBy) {
        String r;
        if (status == CallStatus.COMPLETED && disconnectedBy != null && !disconnectedBy.isBlank()) {
            r = disconnectedBy.trim() + " hung up";
        } else {
            r = dial == null || dial.isBlank() ? status.name() : dial.trim();
        }
        return r.length() > 48 ? r.substring(0, 48) : r;
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    public static String get(Map<String, String> f, String key) {
        String v = f.get(key);
        return v == null || v.isBlank() || "null".equalsIgnoreCase(v.trim()) ? null : v.trim();
    }

    /** "yyyy-MM-dd HH:mm:ss" in IST; a zero/garbage time is null. */
    static Timestamp ts(String s) {
        if (s == null || s.startsWith("0000")) return null;
        try {
            return Timestamp.from(LocalDateTime.parse(s, TS).atZone(IST).toInstant());
        } catch (Exception e) {
            return null;
        }
    }

    /** "HH:MM:SS" (or plain seconds) → seconds. */
    static Integer hms(String s) {
        if (s == null) return null;
        try {
            String[] p = s.split(":");
            int total = 0;
            for (String part : p) total = total * 60 + Integer.parseInt(part.trim());
            return total;
        } catch (Exception e) {
            return null;
        }
    }
}
