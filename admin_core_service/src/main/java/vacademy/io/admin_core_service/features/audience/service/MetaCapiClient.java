package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.netty.channel.ChannelOption;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.netty.http.client.HttpClient;
import vacademy.io.admin_core_service.features.audience.strategy.MetaLeadAdsStrategy;

import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Thin client for the Meta Conversions API events endpoint:
 * POST https://graph.facebook.com/{version}/{dataset_id}/events
 *
 * The token goes in the form body, never in the URL, so it stays out of access logs.
 * Uses the same Graph version as Lead Ads ({@code meta.lead-ads.graph-version}).
 * Never throws for a Meta or network error: the caller gets a {@link Result} and
 * decides (send, split the batch, retry later, or stop the connector).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MetaCapiClient {

    /** Meta accepts at most 1,000 events per request. */
    public static final int MAX_EVENTS_PER_REQUEST = 1000;

    private static final Pattern DATASET_ID = Pattern.compile("^\\d{5,32}$");

    private final WebClient.Builder webClientBuilder;
    private final ObjectMapper objectMapper;

    @Value("${meta.lead-ads.graph-version:" + MetaLeadAdsStrategy.DEFAULT_GRAPH_VERSION + "}")
    private String graphVersion;

    private WebClient webClient;

    /** Explicit timeouts: a hung socket must never wedge the shared scheduler thread. */
    @jakarta.annotation.PostConstruct
    void init() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10000)
                .responseTimeout(Duration.ofSeconds(30));
        this.webClient = webClientBuilder.clone()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
    }

    public static boolean isValidDatasetId(String datasetId) {
        return datasetId != null && DATASET_ID.matcher(datasetId.trim()).matches();
    }

    /**
     * Send one batch. {@code testEventCode} is only for the admin's test send: with it,
     * Meta shows the events in Events Manager → Test Events and does not use them for ads.
     */
    public Result send(String datasetId, String accessToken, List<JsonNode> events, String testEventCode) {
        if (events.isEmpty()) return Result.ok(0, null);
        if (events.size() > MAX_EVENTS_PER_REQUEST) {
            throw new IllegalArgumentException("At most " + MAX_EVENTS_PER_REQUEST + " events per request");
        }
        String version = graphVersion == null || graphVersion.isBlank()
                ? MetaLeadAdsStrategy.DEFAULT_GRAPH_VERSION : graphVersion.trim();
        String url = "https://graph.facebook.com/" + version + "/" + datasetId.trim() + "/events";

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        try {
            ArrayNode data = objectMapper.createArrayNode();
            events.forEach(data::add);
            form.add("data", objectMapper.writeValueAsString(data));
        } catch (Exception e) {
            return Result.error(0, 0, 0, "Could not build the request: " + e.getMessage(), null, Kind.DATA);
        }
        form.add("access_token", accessToken);
        if (StringUtils.hasText(testEventCode)) form.add("test_event_code", testEventCode.trim());

        try {
            JsonNode body = webClient.post().uri(url)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData(form))
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .block();
            int received = body == null ? 0 : body.path("events_received").asInt(0);
            String trace = body == null ? null : textOrNull(body, "fbtrace_id");
            return Result.ok(received, trace);
        } catch (WebClientResponseException e) {
            return fromErrorResponse(e);
        } catch (Exception e) {
            // Timeout, DNS, connection reset: nothing reached Meta, try again later.
            log.warn("Meta CAPI request to dataset {} failed before a response: {}", datasetId, e.getMessage());
            return Result.error(0, 0, 0, "Network error: " + e.getMessage(), null, Kind.TRANSIENT);
        }
    }

    private Result fromErrorResponse(WebClientResponseException e) {
        int http = e.getStatusCode().value();
        int code = 0;
        int subcode = 0;
        String message = e.getStatusText();
        String trace = null;
        try {
            JsonNode err = objectMapper.readTree(e.getResponseBodyAsString()).path("error");
            code = err.path("code").asInt(0);
            subcode = err.path("error_subcode").asInt(0);
            String userMsg = textOrNull(err, "error_user_msg");
            String msg = textOrNull(err, "message");
            message = userMsg != null ? (msg != null ? msg + " / " + userMsg : userMsg) : (msg != null ? msg : message);
            trace = textOrNull(err, "fbtrace_id");
        } catch (Exception ignored) {
            // Non-JSON body: keep the HTTP status text.
        }
        return Result.error(http, code, subcode, message, trace, classify(http, code, subcode));
    }

    /**
     * AUTH: the token or the dataset is wrong, so no event from this connector can go
     * through until the admin fixes the settings.
     * TRANSIENT: Meta-side trouble or rate limit, so retry the same events later.
     * DATA: something in the events was rejected, so split the batch to find which.
     */
    static Kind classify(int http, int code, int subcode) {
        // 190 bad or expired token, 10 and 200-299 permission denied, 102 session error.
        if (code == 190 || code == 102 || code == 10 || (code >= 200 && code <= 299)) return Kind.AUTH;
        // 100 + 33: the dataset id does not exist or this token cannot see it.
        if (code == 100 && subcode == 33) return Kind.AUTH;
        // 1 and 2 unknown or temporary, 4 17 32 613 80004 rate limits.
        if (code == 1 || code == 2 || code == 4 || code == 17 || code == 32 || code == 613 || code == 80004) {
            return Kind.TRANSIENT;
        }
        if (http == 401 || http == 403) return Kind.AUTH;
        if (http >= 500 || http == 429) return Kind.TRANSIENT;
        return Kind.DATA;
    }

    private static String textOrNull(JsonNode node, String key) {
        JsonNode v = node.path(key);
        return v.isMissingNode() || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }

    public enum Kind { OK, AUTH, TRANSIENT, DATA }

    public record Result(Kind kind, int eventsReceived, int httpStatus, int errorCode, int errorSubcode,
                         String message, String fbtraceId) {
        static Result ok(int received, String trace) {
            return new Result(Kind.OK, received, 200, 0, 0, null, trace);
        }

        static Result error(int http, int code, int subcode, String message, String trace, Kind kind) {
            return new Result(kind, 0, http, code, subcode, message, trace);
        }

        public boolean ok() {
            return kind == Kind.OK;
        }

        /** Short text for the log and the connector card. */
        public String describe() {
            if (ok()) return "OK";
            StringBuilder sb = new StringBuilder();
            if (errorCode != 0) sb.append("Meta error ").append(errorCode);
            if (errorSubcode != 0) sb.append("/").append(errorSubcode);
            if (sb.length() == 0 && httpStatus != 0) sb.append("HTTP ").append(httpStatus);
            if (message != null) sb.append(sb.length() > 0 ? ": " : "").append(message);
            String s = sb.toString();
            return s.length() > 1000 ? s.substring(0, 1000) : s;
        }
    }
}
