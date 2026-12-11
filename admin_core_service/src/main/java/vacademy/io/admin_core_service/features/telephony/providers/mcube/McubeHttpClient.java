package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import vacademy.io.admin_core_service.core.external.ExternalCallLog;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderCredentials;
import vacademy.io.common.exceptions.VacademyException;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The only class that speaks MCUBE's HTTP API.
 *
 * <p>Probed against the live API on 2026-12-09:
 * <ul>
 *   <li>The body must be JSON — a form post is answered "Invalid Request".</li>
 *   <li>The token rides in the body as {@code HTTP_AUTHORIZATION}; a {@code Bearer}
 *       header is accepted too, so we send both.</li>
 *   <li>A business failure comes back as HTTP 200 with {@code "status": false} and a
 *       {@code msg} (e.g. "Executive is not opted for Outbound Calls or agent is in
 *       oncall"); success is {@code "status": "succ"} with a {@code callid}. An invalid
 *       token is an empty HTTP 500.</li>
 * </ul>
 * The token field name matches ExternalCallLog's redaction pattern ("authorization"),
 * so it never lands in the vendor-call log. The body is sent as pre-encoded bytes because
 * RestTemplate's DEBUG line prints the body object, which would put the token in the app log.
 */
@Component
public class McubeHttpClient {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DEFAULT_BASE = "https://api.mcube.com";

    @Value("${telephony.request-timeout-ms:8000}")
    private int requestTimeoutMs;

    private RestTemplate restTemplate;

    @jakarta.annotation.PostConstruct
    public void init() {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(3));
        f.setReadTimeout(Duration.ofMillis(requestTimeoutMs));
        this.restTemplate = ExternalCallLog.attach(new RestTemplate(f));
    }

    /**
     * Place one click-to-call. MCUBE rings {@code agentNumber} first, then bridges
     * {@code customerNumber}. Returns MCUBE's call id.
     */
    public String outboundCall(ProviderCredentials creds, String agentNumber, String customerNumber,
                               String callbackUrl, String refId) {
        String token = creds.secret(McubeProviderDescriptor.API_TOKEN);
        if (token == null || token.isBlank()) {
            throw new VacademyException("MCUBE API token is not set — add it under Settings → Calling.");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("HTTP_AUTHORIZATION", token.trim());
        body.put("exenumber", agentNumber);
        body.put("custnumber", customerNumber);
        // "1" = MCUBE's account default callback; a URL = per-call callback.
        body.put("refurl", callbackUrl == null || callbackUrl.isBlank() ? 1 : callbackUrl);
        if (refId != null) body.put("refid", refId);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
        headers.setBearerAuth(token.trim());

        byte[] json;
        try {
            json = JSON.writeValueAsBytes(body);
        } catch (IOException e) {
            throw new VacademyException("Could not build the MCUBE request");
        }

        String text;
        try {
            ResponseEntity<String> resp = restTemplate.exchange(
                    URI.create(base(creds) + "/Restmcube-api/outbound-calls"),
                    HttpMethod.POST, new HttpEntity<>(json, headers), String.class);
            text = resp.getBody();
        } catch (RestClientResponseException e) {
            String b = e.getResponseBodyAsString();
            if (e.getStatusCode().value() == 500 && (b == null || b.isBlank())) {
                throw new VacademyException("MCUBE rejected the API token (unauthorized)");
            }
            throw new VacademyException("MCUBE call failed: HTTP " + e.getStatusCode().value()
                    + (b == null || b.isBlank() ? "" : " " + b));
        }
        return parseCallId(text);
    }

    /** Pulled out for tests: MCUBE's reply → call id, or a VacademyException carrying msg. */
    static String parseCallId(String text) {
        JsonNode n;
        try {
            n = text == null || text.isBlank() ? null : JSON.readTree(text);
        } catch (Exception e) {
            throw new VacademyException("Unexpected reply from MCUBE");
        }
        if (n == null) throw new VacademyException("MCUBE rejected the API token (unauthorized)");
        String status = n.path("status").asText("");
        String msg = n.path("msg").asText("");
        String callId = n.path("callid").asText("");
        boolean ok = status.toLowerCase(Locale.ROOT).startsWith("succ") || "true".equalsIgnoreCase(status);
        if (!ok || callId.isBlank()) {
            throw new VacademyException("MCUBE: " + (msg.isBlank() ? "call was not placed" : msg));
        }
        return callId;
    }

    /** GET a recording. MCUBE hands out plain S3 links; no auth header is needed. */
    public InputStream openRecording(String recordingUrl) throws IOException {
        URL url = URI.create(recordingUrl).toURL();
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(5_000);
        c.setReadTimeout(60_000);
        c.setInstanceFollowRedirects(false);
        int code = c.getResponseCode();
        if (code != 200) {
            c.disconnect();
            throw new IOException("MCUBE recording fetch HTTP " + code);
        }
        return c.getInputStream();
    }

    private static String base(ProviderCredentials creds) {
        String b = creds.conf(McubeProviderDescriptor.BASE_URL);
        b = b == null || b.isBlank() ? DEFAULT_BASE : b.trim();
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }
}
