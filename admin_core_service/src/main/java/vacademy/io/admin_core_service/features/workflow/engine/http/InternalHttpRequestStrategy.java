package vacademy.io.admin_core_service.features.workflow.engine.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.util.UriComponentsBuilder;
import vacademy.io.admin_core_service.features.workflow.dto.HttpRequestNodeConfigDTO;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.admin_core_service.features.workflow.util.LoggedValues;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils; // Assuming this path

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
@RequiredArgsConstructor
public class InternalHttpRequestStrategy implements HttpRequestStrategy {

    private final HttpHelperUtils httpHelperUtils;
    private final InternalClientUtils internalClientUtils; // Assuming this is injected

    /** INTERNAL requests are signed as this service, whatever client name the node names. */
    @Value("${spring.application.name:admin_core_service}")
    private String ownClientName;

    // The only targets an INTERNAL request may go to: this service's own configured service URLs
    // and our own public API origins.
    @Value("${auth.server.baseurl:}")
    private String authServerBaseUrl;
    @Value("${notification.server.baseurl:}")
    private String notificationServerBaseUrl;
    @Value("${assessment.server.baseurl:}")
    private String assessmentServerBaseUrl;
    @Value("${media.server.baseurl:}")
    private String mediaServerBaseUrl;
    @Value("${community.server.baseurl:}")
    private String communityServerBaseUrl;
    @Value("${ai.service.url:}")
    private String aiServiceUrl;
    /**
     * Our own public API origins (comma separated). Saved INTERNAL nodes reach auth_service through
     * the public host, e.g. https://backend-stage.vacademy.io/auth-service/internal/...
     */
    @Value("${workflow.http.internal-allowed-origins:https://backend-stage.vacademy.io,https://api.vacademy.ai}")
    private String extraAllowedOrigins;

    /**
     * The calls workflows are made of: the user lists of the workflow's institute, and the message
     * filters. An INTERNAL request is signed as this service, so it is one of these; a workflow that
     * calls anything else sends an EXTERNAL request, unsigned.
     */
    static final String CALLS_OF_WORKFLOWS = "POST /auth-service/internal/user/get-users-of-roles-of-institute,"
            + "POST /auth-service/internal/user/get-users-inactive-for-days-or-more-csv,"
            + "POST /notification-service/v1/combot/filter-adjacent-sequence,"
            + "POST /notification-service/v1/combot/filter-inactive-users,"
            + "POST /notification-service/v1/combot/filter-users-by-messages";

    /** The user lists above: they answer for the institute named in this query parameter. */
    private static final String AUTH_SERVICE_PATHS = "/auth-service/";
    private static final String INSTITUTE_PARAMETER = "instituteId";

    /** "METHOD /path", comma separated. The path of a request equals one of these, letter for letter. */
    @Value("${workflow.http.internal-allowed-calls:" + CALLS_OF_WORKFLOWS + "}")
    private String allowedCalls = CALLS_OF_WORKFLOWS;

    /** {@code enforce} (default): a call outside the list, or for another institute, is not sent. {@code log}: only the line. */
    @Value("${workflow.http.internal-calls.mode:enforce}")
    private String callsMode = "enforce";

    @Override
    public boolean canHandle(String requestType) {
        return "INTERNAL".equalsIgnoreCase(requestType);
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> context, HttpRequestNodeConfigDTO.RequestConfig cfg) {
        Map<String, Object> result = new HashMap<>();

        try {
            String clientName = Optional.ofNullable(cfg.getAuthentication())
                    .map(HttpRequestNodeConfigDTO.AuthenticationConfig::getClientName)
                    .orElse(null);

            clientName = httpHelperUtils.evaluateSpel(clientName, context, String.class, clientName);

            if (clientName == null || clientName.isBlank()) {
                log.error("INTERNAL request type requires 'authentication.clientName'.");
                result.put("error", "INTERNAL request missing clientName");
                return result;
            }

            String evaluatedUrl = httpHelperUtils.evaluateSpel(cfg.getUrl(), context, String.class, cfg.getUrl());
            String method = cfg.getMethod().toUpperCase();

            UriComponentsBuilder uriBuilder = UriComponentsBuilder.fromHttpUrl(evaluatedUrl);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            if (cfg.getHeaders() != null && cfg.getHeaders().isObject()) {
                cfg.getHeaders().fields().forEachRemaining(entry -> {
                    String val = httpHelperUtils.evaluateSpel(entry.getValue().asText(), context, String.class, "");
                    headers.add(entry.getKey(), val);
                });
            }

            if (cfg.getQueryParams() != null && cfg.getQueryParams().isObject()) {
                cfg.getQueryParams().fields().forEachRemaining(entry -> {
                    String val = httpHelperUtils.evaluateSpel(entry.getValue().asText(), context, String.class, "");
                    uriBuilder.queryParam(entry.getKey(), val);
                });
            }

            // The internal client utils builds the URL from base + route, but our DTO has a full URL.
            // We'll just pass the final URL as the "baseUrl" and an empty string as the "route".
            // It reads the text once more before it sends, so the address is taken through the same
            // reading here: what is compared below is what goes out.
            String finalUrl = UriComponentsBuilder.fromHttpUrl(uriBuilder.build().toUriString())
                    .build().toUriString().trim();

            Object workflowId = context != null ? context.get("workflowId") : null;
            if (!isOwnServiceUrl(finalUrl)) {
                log.warn("Workflow INTERNAL request refused: target is not one of this service's configured "
                        + "service URLs (host={}, workflowId={})", hostOf(finalUrl), workflowId);
                result.put("error", "INTERNAL request target is not an allowed service URL");
                return result;
            }
            String refusal = refusal(method, finalUrl);
            if (refusal != null) {
                boolean onlyLog = "log".equalsIgnoreCase(callsMode == null ? "" : callsMode.trim());
                WorkflowRun run = WorkflowRun.current();
                log.warn("WORKFLOW_INTERNAL_CALL_NOT_ALLOWED reason={} method={} path={} workflowId={} instituteId={} mode={}",
                        refusal, shown(method), shown(URI.create(finalUrl).getRawPath()),
                        run == null ? null : run.workflowId(), run == null ? null : run.instituteId(),
                        onlyLog ? "log" : "enforce");
                if (!onlyLog) {
                    result.put("error", NOT_A_CALL.equals(refusal)
                            ? "INTERNAL request: this method and path are not among the calls open to workflows."
                            : "INTERNAL request: instituteId has to be the workflow's own institute.");
                    return result;
                }
            }
            // A message filter answers for one institute: the request says for which, when the node does not.
            WorkflowRun ofWorkflow = WorkflowRun.current();
            if (ofWorkflow != null && ofWorkflow.instituteId() != null
                    && URI.create(finalUrl).getRawPath().startsWith("/notification-service/v1/combot/filter-")
                    && pairsOf(URI.create(finalUrl).getRawQuery(), INSTITUTE_PARAMETER).isEmpty()) {
                finalUrl = UriComponentsBuilder.fromHttpUrl(finalUrl)
                        .queryParam(INSTITUTE_PARAMETER, ofWorkflow.instituteId()).build().toUriString();
            }
            if (!ownClientName.equals(clientName)) {
                log.warn("Workflow INTERNAL request: node's clientName ignored, signing as this service (workflowId={})",
                        workflowId);
            }
            clientName = ownClientName;

            Object requestBody = null;
            if (cfg.getBody() != null && !"GET".equals(method) && !"DELETE".equals(method)) {
                requestBody = httpHelperUtils.evaluateBodyExpressions(cfg.getBody(), context);
            }

            log.info("Executing INTERNAL HTTP {} → {} for client: {}", method, finalUrl, clientName);
            if (requestBody != null && log.isDebugEnabled()) {
                log.debug("Request body: {}, {} characters as text", LoggedValues.about(requestBody),
                        String.valueOf(requestBody).length());
            }

            // Using the makeHmacRequest that accepts additional headers
            ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                    clientName,
                    method,
                    finalUrl, // Pass final URL as baseUrl
                    "",       // Pass empty string as route
                    requestBody,
                    headers
            );

            result.putAll(httpHelperUtils.processResponse(response));

        } catch (HttpClientErrorException e) {
            log.error("HTTP Client Error (INTERNAL): {} {} - {}", cfg.getMethod(), cfg.getUrl(), e.getStatusCode(),
                    LoggedValues.printed(e));
            result.putAll(httpHelperUtils.processHttpClientError(e));
        } catch (Exception e) {
            // The text of an answer of 500 or more quotes the answer.
            log.error("Error executing InternalHttpRequestStrategy: {}", LoggedValues.text(e.getMessage()),
                    LoggedValues.printed(e));
            result.put("error", "InternalHttpRequestStrategy failed: " + e.getMessage());
        }
        return result;
    }

    private static final String NOT_A_CALL = "call";
    private static final String NOT_ITS_INSTITUTE = "institute";

    /**
     * Why this request is not one a workflow may send, or null when it is. The path is compared as it is
     * written, so a path with an escape, a parameter or a slash at its end is another path. The
     * institute is the one on the workflow's own row ({@link WorkflowRun}), not the one in the run
     * context, and the request names it once, letter for letter.
     */
    private String refusal(String method, String url) {
        URI uri = URI.create(url.trim());
        String path = uri.getRawPath();
        if (!allowedCalls().contains(method + " " + path)) {
            return NOT_A_CALL;
        }
        List<String> institutes = pairsOf(uri.getRawQuery(), INSTITUTE_PARAMETER);
        if (institutes.isEmpty() && !path.startsWith(AUTH_SERVICE_PATHS)) {
            return null;
        }
        WorkflowRun run = WorkflowRun.current();
        boolean itsOwn = run != null && run.instituteId() != null
                && institutes.equals(List.of(INSTITUTE_PARAMETER + "=" + run.instituteId()));
        return itsOwn ? null : NOT_ITS_INSTITUTE;
    }

    private List<String> allowedCalls() {
        List<String> out = new ArrayList<>();
        for (String call : (allowedCalls == null ? "" : allowedCalls).split(",")) {
            if (!call.isBlank()) {
                out.add(call.trim());
            }
        }
        return out;
    }

    /**
     * Every pair of the query that is named {@code name}, as it is written; a name with an escape in it
     * counts too. An escape never reaches the receiving service as the character it stands for, because
     * the client utility writes its % anew, so only a pair without one is what it says.
     */
    private static List<String> pairsOf(String rawQuery, String name) {
        List<String> out = new ArrayList<>();
        for (String pair : (rawQuery == null ? "" : rawQuery).split("&")) {
            int eq = pair.indexOf('=');
            if (name.equals(URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8))) {
                out.add(pair);
            }
        }
        return out;
    }

    /** For the log line: no ids or numbers a workflow put into the path, no odd characters, not too long. */
    private static String shown(String value) {
        String out = String.valueOf(value).replaceAll("[0-9a-fA-F-]{20,}|[0-9]{5,}", "#")
                .replaceAll("[^A-Za-z0-9/_.#-]", "_");
        return out.length() > 120 ? out.substring(0, 120) : out;
    }

    /** Scheme, host and port of {@code url} equal one of this service's configured service base URLs. */
    boolean isOwnServiceUrl(String url) {
        String origin = origin(url);
        if (origin == null) {
            return false;
        }
        for (String base : ownServiceBaseUrls()) {
            if (origin.equals(origin(base))) {
                return true;
            }
        }
        return false;
    }

    private List<String> ownServiceBaseUrls() {
        List<String> out = new ArrayList<>();
        for (String base : new String[] {authServerBaseUrl, notificationServerBaseUrl, assessmentServerBaseUrl,
                mediaServerBaseUrl, communityServerBaseUrl, aiServiceUrl}) {
            if (base != null && !base.isBlank()) {
                out.add(base.trim());
            }
        }
        if (extraAllowedOrigins != null) {
            for (String origin : extraAllowedOrigins.split(",")) {
                if (!origin.isBlank()) {
                    out.add(origin.trim());
                }
            }
        }
        return out;
    }

    /** "scheme://host:port" with the default port filled in, or null when not an http(s) URL. */
    static String origin(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (port == -1) {
                if (scheme.equals("http")) {
                    port = 80;
                } else if (scheme.equals("https")) {
                    port = 443;
                } else {
                    return null;
                }
            }
            return scheme + "://" + host.toLowerCase(Locale.ROOT) + ":" + port;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String hostOf(String url) {
        try {
            return URI.create(url.trim()).getHost();
        } catch (Exception e) {
            return null;
        }
    }
}