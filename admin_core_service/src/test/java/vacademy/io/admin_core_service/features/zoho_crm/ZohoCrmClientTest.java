package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Real HTTP against a local stand-in for Zoho. The stand-in answers what Zoho's docs describe, so
 * this proves our requests and error handling, not that Zoho itself accepts them.
 */
class ZohoCrmClientTest {

    private record Seen(String host, String method, String uri, String auth, String body) {
    }

    private final ObjectMapper json = new ObjectMapper();
    private final ZohoCrmStore store = mock(ZohoCrmStore.class);
    private final TokenEncryptionService crypto = mock(TokenEncryptionService.class);
    private final ZohoCrmClient zoho = new ZohoCrmClient(store, crypto, json);
    private final List<Seen> seen = new ArrayList<>();
    private final Deque<Map.Entry<Integer, String>> replies = new ArrayDeque<>();
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", x -> {
            seen.add(new Seen(x.getRequestHeaders().getFirst("X-Real-Host"), x.getRequestMethod(),
                    x.getRequestURI().toString(), x.getRequestHeaders().getFirst("Authorization"),
                    new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            Map.Entry<Integer, String> r = replies.isEmpty() ? Map.entry(500, "unexpected request") : replies.poll();
            byte[] b = r.getValue().getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(r.getKey(), b.length == 0 ? -1 : b.length);
            if (b.length > 0) x.getResponseBody().write(b);
            x.close();
        });
        server.start();

        // The client only talks to real Zoho hosts, so the request is turned round underneath it.
        HttpClient real = HttpClient.newHttpClient();
        HttpClient routed = mock(HttpClient.class);
        when(routed.send(any(HttpRequest.class), any())).thenAnswer(i -> {
            HttpRequest q = i.getArgument(0);
            URI u = q.uri();
            String query = u.getRawQuery() == null ? "" : "?" + u.getRawQuery();
            HttpRequest local = HttpRequest.newBuilder(q, (n, v) -> true).header("X-Real-Host", u.getHost())
                    .uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + u.getRawPath() + query)).build();
            return real.send(local, i.<HttpResponse.BodyHandler<?>>getArgument(1));
        });
        ReflectionTestUtils.setField(zoho, "http", routed);
        ReflectionTestUtils.setField(zoho, "clientId", "cid");
        ReflectionTestUtils.setField(zoho, "clientSecret", "s&cret");
        ReflectionTestUtils.setField(zoho, "redirectUri", "https://example.test/cb");
        when(crypto.decrypt(anyString())).thenAnswer(i -> i.<String>getArgument(0).replace("enc:", ""));
        when(crypto.encrypt(anyString())).thenAnswer(i -> "enc:" + i.getArgument(0));
    }

    @AfterEach
    void stop() {
        server.stop(0);
        assertTrue(replies.isEmpty(), "every prepared reply was asked for");
    }

    private void reply(int status, String body) {
        replies.add(Map.entry(status, body));
    }

    private ZohoCrmConnection conn(String accessEnc, Instant expires) {
        ZohoCrmConnection c = new ZohoCrmConnection("inst", "CONNECTED", "org", "Org", "https://accounts.zoho.in",
                "https://www.zohoapis.in", "enc:refresh", accessEnc, expires, "Leads", "agent", "91", true, null, true,
                50, true, Map.of(), Map.of(), null, null, null, "u", null, null, Map.of(), Map.of());
        when(store.connection("inst")).thenReturn(Optional.of(c));
        return c;
    }

    private ZohoCrmConnection fresh() {
        return conn("enc:tok", Instant.now().plusSeconds(3000));
    }

    @Test
    void tradesTheCodeAtTheUsersOwnDataCentre() {
        reply(200, "{\"access_token\":\"A\",\"refresh_token\":\"R\",\"api_domain\":\"https://www.zohoapis.in\",\"expires_in\":3600}");
        ZohoCrmClient.Tokens t = zoho.exchangeCode("https://accounts.zoho.in", "c/1");
        assertEquals("A", t.accessToken());
        assertEquals("R", t.refreshToken());
        assertEquals("https://www.zohoapis.in", t.apiDomain());
        Seen s = seen.get(0);
        assertEquals("accounts.zoho.in", s.host());
        assertEquals("/oauth/v2/token", s.uri());
        assertEquals("grant_type=authorization_code&client_id=cid&client_secret=s%26cret"
                + "&redirect_uri=https%3A%2F%2Fexample.test%2Fcb&code=c%2F1", s.body());
    }

    @Test
    void neverSendsTheSecretOrATokenToAnUnknownHost() {
        assertThrows(ZohoCrmException.class, () -> zoho.exchangeCode("https://accounts.zoho.in.evil.test", "c"));
        assertThrows(ZohoCrmException.class, () -> zoho.org("https://evil.test", "A"));
        assertTrue(seen.isEmpty());
        reply(200, "{\"access_token\":\"A\",\"api_domain\":\"https://evil.test\"}");
        assertThrows(ZohoCrmException.class, () -> zoho.exchangeCode("https://accounts.zoho.com", "c"));
    }

    @Test
    void readsNewestLeadsWithTheSavedToken() {
        reply(200, "{\"data\":[{\"id\":\"1\"}],\"info\":{\"more_records\":false}}");
        JsonNode body = zoho.newest(fresh(), List.of("Last_Name", "Created_Time"), 2);
        assertEquals("1", body.path("data").path(0).path("id").asText());
        Seen s = seen.get(0);
        assertEquals("www.zohoapis.in", s.host());
        assertEquals("Zoho-oauthtoken tok", s.auth());
        assertEquals("/crm/v8/Leads?fields=Last_Name%2CCreated_Time&sort_by=Created_Time&sort_order=desc&per_page=200&page=2", s.uri());
    }

    @Test
    void anEmptyModuleIsAnEmptyList() {
        reply(204, "");
        assertFalse(zoho.newest(fresh(), List.of("Last_Name"), 1).path("data").elements().hasNext());
    }

    @Test
    void renewsAnOldTokenAndSavesIt() {
        reply(200, "{\"access_token\":\"new\",\"api_domain\":\"https://www.zohoapis.in\",\"expires_in\":3600}");
        reply(200, "{\"fields\":[{\"api_name\":\"City\"}]}");
        assertEquals("City", zoho.fields(conn("enc:old", Instant.now().plusSeconds(60)), "Leads").path(0).path("api_name").asText());
        assertTrue(seen.get(0).body().startsWith("grant_type=refresh_token") && seen.get(0).body().endsWith("refresh_token=refresh"));
        assertEquals("Zoho-oauthtoken new", seen.get(1).auth());
        verify(store).saveAccessToken(eq("inst"), eq("enc:new"), any());
    }

    @Test
    void aRefusedTokenIsRenewedOnceAndTheRequestRepeated() {
        reply(401, "{\"code\":\"INVALID_TOKEN\",\"status\":\"error\"}");
        reply(200, "{\"access_token\":\"new\",\"api_domain\":\"https://www.zohoapis.in\"}");
        reply(201, "{\"data\":[{\"status\":\"success\",\"code\":\"SUCCESS\"}]}");
        zoho.create(fresh(), "Notes", Map.of("Note_Title", "AI call"));
        assertEquals("{\"data\":[{\"Note_Title\":\"AI call\"}]}", seen.get(2).body());
        assertEquals("Zoho-oauthtoken new", seen.get(2).auth());
    }

    @Test
    void accessRemovedInZohoAsksForANewSignIn() {
        reply(200, "{\"error\":\"invalid_code\"}");
        ZohoCrmException e = assertThrows(ZohoCrmException.class, () -> zoho.fields(conn(null, null), "Leads"));
        assertTrue(e.isReconnectNeeded());
        verify(store).markReconnect(eq("inst"), eq("enc:refresh"), anyString());
    }

    @Test
    void aRecordRefusedInsideA2xxIsAnErrorThatIsNotRetried() throws Exception {
        reply(207, "{\"data\":[{\"status\":\"error\",\"code\":\"INVALID_DATA\",\"message\":\"invalid data\",\"details\":{\"api_name\":\"Lead_Status\"}}]}");
        ZohoCrmException e = assertThrows(ZohoCrmException.class,
                () -> zoho.update(fresh(), "Leads", "42", Map.of("Lead_Status", "X")));
        assertFalse(e.isRetryable());
        assertTrue(e.getMessage().contains("Lead_Status"));
        assertEquals("PUT", seen.get(0).method());
        assertEquals("42", json.readTree(seen.get(0).body()).path("data").path(0).path("id").asText());
    }

    @Test
    void aBusyOrBrokenZohoIsRetried() {
        for (int status : new int[]{429, 503}) {
            reply(status, "<html>");
            assertTrue(assertThrows(ZohoCrmException.class,
                    () -> zoho.create(fresh(), "Notes", Map.of())).isRetryable());
        }
    }
}
