package vacademy.io.admin_core_service.features.telephony.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.telephony.core.TelephonyConfigCache;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeCallWebhookHandler;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeEventIngest;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeProviderDescriptor;
import vacademy.io.admin_core_service.features.telephony.providers.mcube.McubeStickyAgentService;
import vacademy.io.admin_core_service.features.telephony.spi.dto.InboundEnvelope;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCUBE's calls into the CRM. Public (ALLOWED_PATHS); each one needs the institute's
 * webhook secret, as {@code ?key=} or a {@code token} header.
 * <ul>
 *   <li>{@code /events/{instituteId}}: the account-wide On Call / On Hangup push. Can
 *       create call rows. 2xx once processed, 400 without a call id.</li>
 *   <li>{@code /route/{instituteId}?customerNo=}: sticky agent. Asked before an incoming
 *       call is connected; answers the agent number of the lead's counsellor, or an empty
 *       {@code agentNo} so MCUBE uses its round-robin group. Always 200 once the secret
 *       is right, so a fault on our side never blocks a call.</li>
 * </ul>
 * Both: 401 bad secret, 404 when the institute is not on MCUBE. Never 5xx.
 */
@RestController
@RequestMapping("/admin-core-service/v1/telephony/mcube")
public class McubeEventController {

    private static final Logger log = LoggerFactory.getLogger(McubeEventController.class);

    @Autowired private TelephonyConfigCache configCache;
    @Autowired private McubeEventIngest ingest;
    @Autowired private McubeStickyAgentService stickyAgent;

    @RequestMapping(value = "/events/{instituteId}", method = { RequestMethod.POST, RequestMethod.GET })
    public ResponseEntity<Void> events(@PathVariable("instituteId") String instituteId,
                                       HttpServletRequest req,
                                       @RequestBody(required = false) String body) {
        InboundEnvelope env = InboundEnvelope.from(req, body);
        HttpStatus denied = check(instituteId, env, req);
        if (denied != null) return ResponseEntity.status(denied).build();
        try {
            if (!ingest.ingest(instituteId, McubeCallWebhookHandler.fields(env), env.getRawBody())) {
                log.warn("mcube events: no callid for institute {}", instituteId);
                return ResponseEntity.badRequest().build();
            }
        } catch (Exception e) {
            log.error("mcube events: failed for institute {}", instituteId, e);
        }
        return ResponseEntity.ok().build();
    }

    @RequestMapping(value = "/route/{instituteId}", method = { RequestMethod.POST, RequestMethod.GET },
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> route(@PathVariable("instituteId") String instituteId,
                                                     HttpServletRequest req,
                                                     @RequestBody(required = false) String body) {
        InboundEnvelope env = InboundEnvelope.from(req, body);
        HttpStatus denied = check(instituteId, env, req);
        if (denied != null) return ResponseEntity.status(denied).body(reply("failed", "Not allowed", null));

        String caller = callerNumber(env);
        try {
            McubeStickyAgentService.Decision d = stickyAgent.agentFor(instituteId, caller);
            log.info("mcube route: institute={} caller=…{} agent={} ({})", instituteId, tail(caller),
                    d.agentNo() == null ? "round-robin" : "…" + tail(d.agentNo()), d.reason());
            return ResponseEntity.ok(reply("success", d.reason(), d.agentNo()));
        } catch (Exception e) {
            log.error("mcube route: failed for institute {}", instituteId, e);
            return ResponseEntity.ok(reply("success", "Lookup failed", null));
        }
    }

    /** Null when allowed, else the status to answer. */
    private HttpStatus check(String instituteId, InboundEnvelope env, HttpServletRequest req) {
        TelephonyConfigCache.Resolved resolved = configCache.get(instituteId).orElse(null);
        if (resolved == null || !ProviderType.MCUBE.equals(resolved.getConfig().getProviderType())) {
            return HttpStatus.NOT_FOUND;
        }
        String stored = resolved.getCredentials().secret(McubeProviderDescriptor.WEBHOOK_SECRET);
        String presented = env.param("key");
        if (presented == null || presented.isBlank()) presented = req.getHeader("token");
        if (stored == null || stored.isBlank() || presented == null
                || !MessageDigest.isEqual(presented.trim().getBytes(StandardCharsets.UTF_8),
                        stored.getBytes(StandardCharsets.UTF_8))) {
            log.warn("mcube: bad or missing key for institute {}", instituteId);
            return HttpStatus.UNAUTHORIZED;
        }
        return null;
    }

    /** MCUBE's sample sends {@code ?customerNo=}; also read it, or a few likely names, from the body. */
    private static String callerNumber(InboundEnvelope env) {
        String[] names = { "customerNo", "customer_no", "callfrom", "caller", "callto" };
        for (String n : names) {
            String v = env.param(n);
            if (v != null && !v.isBlank()) return v.trim();
        }
        var json = env.json();
        if (json != null && json.isObject()) {
            for (String n : names) {
                String v = json.path(n).asText("");
                if (!v.isBlank()) return v.trim();
            }
        }
        return null;
    }

    private static Map<String, String> reply(String status, String message, String agentNo) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("message", message);
        m.put("agentNo", agentNo == null ? "" : agentNo);
        return m;
    }

    private static String tail(String n) {
        return n == null || n.length() < 4 ? "?" : n.substring(n.length() - 4);
    }
}
