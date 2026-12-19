package vacademy.io.admin_core_service.features.telephony.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiCallResult;
import vacademy.io.admin_core_service.features.telephony.core.CallCentreScope;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.TelephonyCallLog;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiCallResultRepository;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.TelephonyCallLogRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/**
 * The AI call's conversation as turns ({role, text, t?, te?}) for the chat-style
 * transcript in the call log, where the line being spoken is highlighted while
 * the recording plays.
 *
 * <p>Source: the voice bot's own transcript — exact speaker per line. Since
 * 2026-12 the bot's report carries {@code transcriptTurns} with seconds since the
 * call connected (kept verbatim in {@code raw_payload}); older calls only have the
 * {@code role: text} lines in {@code transcript}, returned without times.
 *
 * <p>Same access rule as the recording: staff of the call's institute.
 */
@RestController
@RequestMapping("/admin-core-service/v1/telephony/calls")
public class CallConversationController {

    private static final int MAX_TURNS = 400;

    @Autowired private TelephonyCallLogRepository callLogRepo;
    @Autowired private AiCallResultRepository aiCallResultRepo;
    @Autowired private InstituteAccessValidator instituteAccessValidator;
    @Autowired private CallCentreScope callCentreScope;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @GetMapping("/{callLogId}/conversation")
    public ResponseEntity<Map<String, Object>> conversation(
            @PathVariable String callLogId,
            @RequestParam("instituteId") String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {
        instituteAccessValidator.requireInstituteStaff(user, instituteId);
        TelephonyCallLog row = callLogRepo.findById(callLogId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        if (instituteId == null || !instituteId.equals(row.getInstituteId())) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        callCentreScope.requireCall(instituteId, user.getUserId(), callLogId);
        AiCallResult ai = aiCallResultRepo.findByCallLogIdIn(List.of(callLogId)).stream()
                .filter(r -> instituteId.equals(r.getInstituteId()))
                .max(Comparator.comparing(r -> r.getCreatedAt() == null ? new Timestamp(0) : r.getCreatedAt()))
                .orElse(null);
        if (ai == null) {
            return ResponseEntity.noContent().build();
        }
        List<Map<String, Object>> turns = timedTurns(ai.getRawPayload());
        boolean timed = turns != null;
        if (turns == null) {
            turns = parseTranscript(ai.getTranscript());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("call_log_id", callLogId);
        body.put("timed", timed);
        body.put("turns", turns);
        return ResponseEntity.ok(body);
    }

    /** {@code transcriptTurns} from the bot's report; null when the report has none. */
    List<Map<String, Object>> timedTurns(String rawPayload) {
        if (rawPayload == null || rawPayload.isBlank() || !rawPayload.contains("transcriptTurns")) {
            return null;
        }
        try {
            JsonNode arr = objectMapper.readTree(rawPayload).path("transcriptTurns");
            if (!arr.isArray() || arr.isEmpty()) return null;
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode n : arr) {
                if (out.size() >= MAX_TURNS) break;
                String text = n.path("text").asText("").trim();
                if (text.isEmpty()) continue;
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("role", role(n.path("role").asText("user")));
                t.put("text", text);
                if (n.hasNonNull("t")) t.put("t", n.get("t").asDouble());
                if (n.hasNonNull("te")) t.put("te", n.get("te").asDouble());
                out.add(t);
            }
            return out.isEmpty() ? null : out;
        } catch (Exception e) {
            return null;
        }
    }

    /** "assistant: …" / "user: …" lines → turns without times. A line without a
     *  speaker prefix continues the previous turn. */
    static List<Map<String, Object>> parseTranscript(String transcript) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (transcript == null) return out;
        for (String line : transcript.split("\n")) {
            String l = line.trim();
            if (l.isEmpty()) continue;
            int colon = l.indexOf(':');
            String who = colon > 0 ? l.substring(0, colon).trim().toLowerCase() : "";
            if (who.equals("assistant") || who.equals("user") || who.equals("bot") || who.equals("caller")) {
                String text = l.substring(colon + 1).trim();
                if (text.isEmpty()) continue;
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("role", role(who));
                t.put("text", text);
                out.add(t);
            } else if (!out.isEmpty()) {
                Map<String, Object> last = out.get(out.size() - 1);
                last.put("text", last.get("text") + " " + l);
            }
            if (out.size() >= MAX_TURNS) break;
        }
        return out;
    }

    private static String role(String who) {
        return ("assistant".equals(who) || "bot".equals(who)) ? "agent" : "caller";
    }
}
