package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.entity.OAuthConnectState;
import vacademy.io.admin_core_service.features.audience.repository.OAuthConnectStateRepository;
import vacademy.io.admin_core_service.features.audience.service.OAuthRedirectResolver;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiAgentRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Connecting a Zoho account and its settings.
 *
 * <p><b>Why connecting takes two steps.</b> The callback is public and proves only that somebody
 * approved, not that it was the admin who started. If it stored the sign-in at once, a forwarded
 * approval link would attach a stranger's Zoho to the sender's institute. So the callback parks
 * the encrypted sign-in and hands a one-time code to the browser that approved (in the URL
 * fragment, which is never sent to a server); {@link #complete} needs that code and the same
 * signed-in admin who started.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ZohoCrmConnectService {

    static final String VENDOR = "ZOHO_CRM";
    static final String LANDING = "/settings?selectedTab=aiCalling";
    private static final String DEFAULT_ORIGIN = "https://dash.vacademy.io";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ZohoCrmStore store;
    private final ZohoCrmChatStore chats;
    private final ZohoWhatsAppClient whatsapp;
    private final ZohoCrmClient zoho;
    private final ZohoCrmAccess access;
    private final OAuthConnectStateRepository states;
    private final OAuthRedirectResolver redirects;
    private final TokenEncryptionService crypto;
    private final AiAgentRepository agents;
    private final ObjectMapper json;

    // ── Connect ──────────────────────────────────────────────────────────────────

    String start(String instituteId, String userId, String origin) {
        requireAvailable(instituteId);
        OAuthConnectState s = states.save(OAuthConnectState.builder().instituteId(instituteId).vendor(VENDOR)
                .initiatedBy(userId).frontendOrigin(redirects.normalizeOrigin(origin))
                .expiresAt(LocalDateTime.now().plusMinutes(10)).sessionStatus("PENDING").build());
        return zoho.authorizeUrl(s.getId());
    }

    /** Zoho sent the browser back. Returns where to send it next; never throws. */
    String callback(String code, String stateId, String accountsServer, String error) {
        OAuthConnectState s = null;
        try {
            s = stateId == null ? null : states.findById(stateId).filter(x -> VENDOR.equals(x.getVendor())).orElse(null);
            if (s == null || !"PENDING".equals(s.getSessionStatus()) || s.getExpiresAt().isBefore(LocalDateTime.now())) {
                return landing(s, "zoho_error=expired");
            }
            if (error != null || code == null || code.isBlank()) {
                end(s, "EXPIRED");
                return landing(s, "zoho_error=denied");
            }
            ZohoCrmClient.Tokens t = zoho.exchangeCode(accountsServer, code);
            if (t.refreshToken() == null) {
                end(s, "EXPIRED");
                return landing(s, "zoho_error=failed");
            }
            String proof = newSecret();
            s.setUserTokenEnc(crypto.encrypt(json.writeValueAsString(Map.of("refresh", t.refreshToken(),
                    "access", t.accessToken(), "api", t.apiDomain(), "expires", t.expiresAt().toString(),
                    "accounts", ZohoCrmMapping.trustedOrigin(accountsServer, ZohoCrmMapping.ACCOUNTS_HOSTS)))));
            s.setBrowserNonceHash(sha256(proof));
            end(s, "AUTHORIZED");
            return landing(s, "zoho_session=" + s.getId() + "&zoho_proof=" + proof);
        } catch (Exception e) {
            log.warn("zoho-crm: callback failed for state={}: {}", s == null ? null : s.getId(),
                    e instanceof ZohoCrmException ? e.getMessage() : e.getClass().getSimpleName());
            if (s != null) end(s, "EXPIRED");
            return landing(s, "zoho_error=failed");
        }
    }

    Map<String, Object> complete(String instituteId, String userId, String session, String proof) {
        requireAvailable(instituteId);
        OAuthConnectState s = session == null ? null : states.findValidById(session, LocalDateTime.now()).orElse(null);
        boolean ok = s != null && proof != null && VENDOR.equals(s.getVendor()) && "AUTHORIZED".equals(s.getSessionStatus())
                && instituteId.equals(s.getInstituteId()) && userId != null && userId.equals(s.getInitiatedBy())
                && s.getBrowserNonceHash() != null && MessageDigest.isEqual(
                        s.getBrowserNonceHash().getBytes(StandardCharsets.US_ASCII), sha256(proof).getBytes(StandardCharsets.US_ASCII));
        if (!ok) throw bad("This Zoho sign-in has expired. Please connect again.");
        try {
            JsonNode t = json.readTree(crypto.decrypt(s.getUserTokenEnc()));
            JsonNode org = zoho.org(t.path("api").asText(), t.path("access").asText());
            String orgId = org.path("zgid").asText(org.path("id").asText(""));
            if (orgId.isEmpty()) throw bad("This Zoho user has no Zoho CRM account.");
            store.connect(instituteId, orgId, ZohoCrmMapping.text(org.path("company_name")), t.path("accounts").asText(),
                    t.path("api").asText(), crypto.encrypt(t.path("refresh").asText()),
                    crypto.encrypt(t.path("access").asText()), Instant.parse(t.path("expires").asText()), userId);
            s.setUserTokenEnc(null);
            end(s, "CONSUMED");
            log.info("zoho-crm: connected institute={} org={}", instituteId, orgId);
            return view(instituteId);
        } catch (ZohoCrmException e) {
            throw bad(e.getMessage());
        } catch (java.io.IOException e) {
            throw bad("This Zoho sign-in could not be read. Please connect again.");
        }
    }

    // ── Settings ─────────────────────────────────────────────────────────────────

    /** {available:false} hides the card: not configured here, or not switched on for this institute. */
    Map<String, Object> view(String instituteId) {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean available = zoho.isConfigured() && access.allowed(instituteId);
        m.put("available", available);
        if (!available) return m;
        ZohoCrmConnection c = store.connection(instituteId).orElse(null);
        m.put("status", c == null ? "NONE" : c.status());
        if (c == null) return m;
        m.put("org_name", c.orgName());
        m.put("module", c.module());
        m.put("agent_id", c.agentId());
        m.put("country_code", c.countryCode());
        m.put("auto_call", c.autoCall());
        m.put("test_mode", c.testMode());
        m.put("daily_limit", c.dailyLimit());
        m.put("create_tasks", c.createTasks());
        m.put("variable_map", c.variableMap());
        m.put("status_map", c.statusMap());
        m.put("last_polled_at", c.lastPolledAt() == null ? null : c.lastPolledAt().toString());
        m.put("last_error", c.lastError());
        m.put("wa_new_lead_flow", c.newLeadFlow());
        m.put("wa_result_flows", c.resultFlows());
        m.put("wa_answer_map", c.answerMap());
        List<Map<String, Object>> recent = new ArrayList<>();
        for (ZohoCrmStore.CallRow r : store.recent(instituteId, 20)) {
            recent.add(recent("CALL", r.id(), r.recordName(), r.state(), r.reason(), r.createdAt()));
        }
        for (ZohoCrmChatStore.ChatRow r : chats.recent(instituteId, 20)) {
            recent.add(recent("WHATSAPP", r.id(), r.recordName(), r.state(), r.reason(), r.createdAt()));
        }
        recent.sort(Comparator.comparing((Map<String, Object> x) -> Instant.parse((String) x.get("created_at"))).reversed());
        m.put("recent", recent.size() > 20 ? recent.subList(0, 20) : recent);
        return m;
    }

    private static Map<String, Object> recent(String kind, String id, String name, String state, String reason, Instant at) {
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("id", id);
        x.put("kind", kind);
        x.put("name", name);
        x.put("state", state);
        x.put("reason", reason);
        x.put("created_at", at.toString());
        return x;
    }

    JsonNode whatsappFlows(String instituteId) {
        requireAvailable(instituteId);
        return whatsapp.startable(instituteId);
    }

    /** A newly chosen flow must be one that can be started. One chosen earlier may have been switched off since. */
    private void requireFlows(ZohoCrmConnection saved, ZohoCrmStore.Settings s) {
        Set<String> chosen = new HashSet<>(s.resultFlows().values());
        if (s.newLeadFlow() != null) chosen.add(s.newLeadFlow());
        chosen.removeAll(saved.resultFlows().values());
        chosen.remove(saved.newLeadFlow());
        if (chosen.isEmpty()) return;
        whatsapp.startable(saved.instituteId()).forEach(f -> chosen.remove(f.path("id").asText()));
        if (!chosen.isEmpty()) {
            throw bad("That WhatsApp flow cannot be used. It must be switched on and begin with an approved template.");
        }
    }

    Map<String, Object> save(String instituteId, ZohoCrmStore.Settings given) {
        ZohoCrmConnection saved = requireConnected(instituteId);
        ZohoCrmStore.Settings s = new ZohoCrmStore.Settings(given.module(), given.agentId(), given.countryCode(),
                given.autoCall(), given.testMode(), given.dailyLimit(), given.createTasks(), given.variableMap(),
                given.statusMap(), given.newLeadFlow() == null || given.newLeadFlow().isBlank() ? null : given.newLeadFlow(),
                filled(given.resultFlows()), filled(given.answerMap()));
        if (!ZohoCrmMapping.MODULES.contains(String.valueOf(s.module()))) throw bad("Choose Leads or Contacts.");
        if (s.countryCode() == null || !s.countryCode().matches("^[1-9][0-9]{0,2}$")) throw bad("Country code must be 1 to 3 digits, like 91.");
        if (s.dailyLimit() < 1 || s.dailyLimit() > 1000) throw bad("Daily limit must be between 1 and 1000.");
        boolean hasAgent = s.agentId() != null && !s.agentId().isBlank();
        if (s.autoCall() && !hasAgent) throw bad("Choose an AI agent first.");
        if (hasAgent && agents.findByIdAndInstituteId(s.agentId(), instituteId).isEmpty()) throw bad("That AI agent no longer exists.");
        if (s.variableMap().size() > 30 || s.statusMap().size() > 50 || s.resultFlows().size() > 50
                || s.answerMap().size() > 50) throw bad("Too many mappings.");
        // These names go into a Zoho request, so only real API names are accepted.
        if (Stream.concat(s.variableMap().values().stream(), s.answerMap().values().stream()).anyMatch(f -> f == null || !f.matches("^[A-Za-z][A-Za-z0-9_]{0,99}$"))) {
            throw bad("One of the Zoho fields is not valid.");
        }
        requireFlows(saved, s);
        store.saveSettings(instituteId, new ZohoCrmStore.Settings(s.module(), hasAgent ? s.agentId() : null,
                s.countryCode(), s.autoCall(), s.testMode(), s.dailyLimit(), s.createTasks(), s.variableMap(), s.statusMap(),
                s.newLeadFlow(), s.resultFlows(), s.answerMap()));
        return view(instituteId);
    }

    /** The module's fields, for the mapping dropdowns. Lead_Status carries its choices. */
    List<Map<String, Object>> fields(String instituteId, String module) {
        ZohoCrmConnection c = requireConnected(instituteId);
        if (!ZohoCrmMapping.MODULES.contains(String.valueOf(module))) throw bad("Choose Leads or Contacts.");
        try {
            List<Map<String, Object>> out = new ArrayList<>();
            for (JsonNode f : zoho.fields(c, module)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("api_name", f.path("api_name").asText());
                m.put("label", f.path("field_label").asText(f.path("api_name").asText()));
                List<String> options = new ArrayList<>();
                for (JsonNode p : f.path("pick_list_values")) {
                    String v = ZohoCrmMapping.text(p.path("actual_value"));
                    if (v != null && !"-None-".equals(v)) options.add(v);
                }
                m.put("options", options);
                out.add(m);
            }
            return out;
        } catch (ZohoCrmException e) {
            throw bad(e.getMessage());
        }
    }

    void disconnect(String instituteId) {
        store.disconnect(instituteId);
        log.info("zoho-crm: disconnected institute={}", instituteId);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────

    private void requireAvailable(String instituteId) {
        if (!zoho.isConfigured() || !access.allowed(instituteId)) {
            throw new VacademyException(HttpStatus.FORBIDDEN, "Zoho CRM is not available for this account yet.");
        }
    }

    private ZohoCrmConnection requireConnected(String instituteId) {
        requireAvailable(instituteId);
        return store.connection(instituteId).filter(ZohoCrmConnection::isConnected)
                .orElseThrow(() -> bad("Connect Zoho CRM first."));
    }

    private static Map<String, String> filled(Map<String, String> m) {
        Map<String, String> out = new LinkedHashMap<>(m);
        out.values().removeIf(v -> v == null || v.isBlank());
        return out;
    }

    private void end(OAuthConnectState s, String status) {
        s.setSessionStatus(status);
        states.save(s);
    }

    private String landing(OAuthConnectState s, String fragment) {
        String origin = s == null ? null : redirects.normalizeOrigin(s.getFrontendOrigin());
        boolean trusted = origin != null && redirects.isAllowedOrigin(s.getInstituteId(), origin);
        return (trusted ? origin : DEFAULT_ORIGIN) + LANDING + "#" + fragment;
    }

    private static VacademyException bad(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }

    private static String newSecret() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String sha256(String v) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
