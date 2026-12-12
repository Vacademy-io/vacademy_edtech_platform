package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Zoho CRM API v8 over HTTP. Tokens and the client secret are only ever sent to the hosts listed
 * in {@link ZohoCrmMapping}, redirects are not followed, and neither appears in a log or an error.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ZohoCrmClient {

    static final String SCOPES = String.join(",", "ZohoCRM.modules.leads.READ", "ZohoCRM.modules.leads.UPDATE",
            "ZohoCRM.modules.contacts.READ", "ZohoCRM.modules.contacts.UPDATE", "ZohoCRM.modules.calls.CREATE",
            "ZohoCRM.modules.notes.CREATE", "ZohoCRM.modules.tasks.CREATE", "ZohoCRM.settings.fields.READ",
            "ZohoCRM.org.READ");

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    /** Refresh this long before Zoho's one hour is up. */
    private static final Duration EARLY = Duration.ofMinutes(5);

    record Tokens(String accessToken, String refreshToken, String apiDomain, Instant expiresAt) {
    }

    private final ZohoCrmStore store;
    private final TokenEncryptionService crypto;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Value("${zoho.crm.client-id:}")
    private String clientId;
    @Value("${zoho.crm.client-secret:}")
    private String clientSecret;
    @Value("${zoho.crm.redirect-uri:}")
    private String redirectUri;

    boolean isConfigured() {
        return !clientId.isBlank() && !clientSecret.isBlank() && !redirectUri.isBlank();
    }

    // ── Sign-in ──────────────────────────────────────────────────────────────────

    /** Zoho sends EU, AU and IN users on from the .com page to their own data centre. */
    String authorizeUrl(String state) {
        return "https://accounts.zoho.com/oauth/v2/auth?" + form(ordered("scope", SCOPES, "client_id", clientId,
                "response_type", "code", "access_type", "offline", "prompt", "consent",
                "redirect_uri", redirectUri, "state", state));
    }

    Tokens exchangeCode(String accountsServer, String code) {
        return token(accountsServer, ordered("grant_type", "authorization_code", "client_id", clientId,
                "client_secret", clientSecret, "redirect_uri", redirectUri, "code", code));
    }

    private Tokens token(String accountsServer, Map<String, String> params) {
        String origin = ZohoCrmMapping.trustedOrigin(accountsServer, ZohoCrmMapping.ACCOUNTS_HOSTS);
        if (origin == null) throw new ZohoCrmException("Unknown Zoho sign-in server.", false, false);
        JsonNode body = send(HttpRequest.newBuilder(URI.create(origin + "/oauth/v2/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(params)))).body();
        String access = body.path("access_token").asText("");
        if (access.isEmpty()) {
            String error = body.path("error").asText("unknown_error");
            // invalid_code on a refresh means the user removed our access in Zoho.
            boolean revoked = "invalid_code".equals(error);
            throw new ZohoCrmException(revoked ? "Zoho no longer accepts this sign-in. Connect Zoho again."
                    : "Zoho sign-in failed (" + error.replaceAll("[^A-Za-z0-9_ ]", "") + ").", revoked, !revoked);
        }
        String api = ZohoCrmMapping.trustedOrigin(body.path("api_domain").asText(null), ZohoCrmMapping.API_HOSTS);
        if (api == null) throw new ZohoCrmException("Zoho returned an unknown API address.", false, false);
        String refresh = body.path("refresh_token").asText("");
        return new Tokens(access, refresh.isEmpty() ? null : refresh, api,
                Instant.now().plusSeconds(body.path("expires_in").asLong(3600)));
    }

    private String accessToken(ZohoCrmConnection given, boolean force) {
        // Re-read: another pod may have refreshed since the caller loaded the row. Zoho allows
        // only ten new tokens in ten minutes, so a valid one is always reused.
        ZohoCrmConnection c = store.connection(given.instituteId()).filter(x -> x.orgId().equals(given.orgId()))
                .orElseThrow(() -> new ZohoCrmException("Zoho is not connected.", false, false));
        boolean fresh = c.accessTokenEnc() != null && c.accessExpiresAt() != null
                && c.accessExpiresAt().isAfter(Instant.now().plus(EARLY));
        boolean replaced = !java.util.Objects.equals(c.accessTokenEnc(), given.accessTokenEnc());
        if (fresh && (!force || replaced)) return crypto.decrypt(c.accessTokenEnc());
        try {
            Tokens t = token(c.accountsServer(), ordered("grant_type", "refresh_token", "client_id", clientId,
                    "client_secret", clientSecret, "refresh_token", crypto.decrypt(c.refreshTokenEnc())));
            store.saveAccessToken(c.instituteId(), crypto.encrypt(t.accessToken()), t.expiresAt());
            return t.accessToken();
        } catch (ZohoCrmException e) {
            if (e.isReconnectNeeded()) store.markReconnect(c.instituteId(), c.refreshTokenEnc(), e.getMessage());
            throw e;
        }
    }

    // ── CRM ──────────────────────────────────────────────────────────────────────

    /** The account's own details, read with a token that is not saved yet. */
    JsonNode org(String apiDomain, String accessToken) {
        Reply r = send(request(apiDomain, "/crm/v8/org", accessToken).GET());
        if (r.status() != 200) throw failure(r);
        return r.body().path("org").path(0);
    }

    JsonNode fields(ZohoCrmConnection c, String module) {
        return call(c, "GET", "/crm/v8/settings/fields?module=" + module, null).path("fields");
    }

    /** Newest records first. An empty module answers 204, which is an empty list here. */
    JsonNode newest(ZohoCrmConnection c, List<String> fields, int page) {
        return call(c, "GET", "/crm/v8/" + c.module() + "?" + form(ordered("fields", String.join(",", fields),
                "sort_by", "Created_Time", "sort_order", "desc", "per_page", "200", "page", String.valueOf(page))), null);
    }

    void create(ZohoCrmConnection c, String module, Map<String, Object> record) {
        requireSuccess(call(c, "POST", "/crm/v8/" + module, Map.of("data", List.of(record))));
    }

    void update(ZohoCrmConnection c, String module, String recordId, Map<String, Object> values) {
        Map<String, Object> record = new LinkedHashMap<>(values);
        record.put("id", recordId);
        requireSuccess(call(c, "PUT", "/crm/v8/" + module, Map.of("data", List.of(record))));
    }

    private JsonNode call(ZohoCrmConnection c, String method, String path, Object body) {
        Reply r = send(build(c, method, path, body, accessToken(c, false)));
        if (r.status() == 401 && "INVALID_TOKEN".equals(r.body().path("code").asText())) {
            r = send(build(c, method, path, body, accessToken(c, true)));
        }
        if (r.status() == 204 || r.status() == 304) return MissingNode.getInstance();
        if (r.status() >= 200 && r.status() < 300) return r.body();
        throw failure(r);
    }

    private HttpRequest.Builder build(ZohoCrmConnection c, String method, String path, Object body, String token) {
        HttpRequest.Builder b = request(c.apiDomain(), path, token);
        if (body == null) return b.method(method, HttpRequest.BodyPublishers.noBody());
        try {
            return b.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpRequest.Builder request(String apiDomain, String path, String token) {
        String origin = ZohoCrmMapping.trustedOrigin(apiDomain, ZohoCrmMapping.API_HOSTS);
        if (origin == null) throw new ZohoCrmException("Unknown Zoho API address.", false, false);
        return HttpRequest.newBuilder(URI.create(origin + path)).header("Authorization", "Zoho-oauthtoken " + token);
    }

    /** Zoho answers 2xx for the batch and reports each record's own failure inside it. */
    private static void requireSuccess(JsonNode body) {
        JsonNode first = body.path("data").path(0);
        if ("success".equalsIgnoreCase(first.path("status").asText())) return;
        throw rejected(first);
    }

    private static ZohoCrmException failure(Reply r) {
        JsonNode first = r.body().path("data").path(0);
        boolean retryable = r.status() == 429 || r.status() >= 500 || r.status() == 401;
        if (!retryable) return rejected(first.isMissingNode() ? r.body() : first);
        return new ZohoCrmException("Zoho is not available right now (HTTP " + r.status() + ").", false, true);
    }

    private static ZohoCrmException rejected(JsonNode n) {
        String code = n.path("code").asText("ERROR");
        String field = n.path("details").path("api_name").asText("");
        boolean busy = "TOO_MANY_REQUESTS".equals(code) || "RECORD_LOCKED".equals(code);
        return new ZohoCrmException("Zoho refused: " + ZohoCrmMapping.cut(n.path("message").asText(code), 200) + " ("
                + code + (field.isEmpty() ? "" : ", " + field) + ")", false, busy);
    }

    private record Reply(int status, JsonNode body) {
    }

    private Reply send(HttpRequest.Builder b) {
        try {
            HttpResponse<String> r = http.send(b.timeout(TIMEOUT).header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode body;
            try {
                body = r.body() == null || r.body().isBlank() ? MissingNode.getInstance() : json.readTree(r.body());
            } catch (IOException e) {
                body = MissingNode.getInstance();
            }
            return new Reply(r.statusCode(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ZohoCrmException("Interrupted.", false, true);
        } catch (IOException e) {
            throw new ZohoCrmException("Could not reach Zoho.", false, true);
        }
    }

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static String form(Map<String, String> params) {
        return params.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
