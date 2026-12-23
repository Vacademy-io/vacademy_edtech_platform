package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.workflow.dto.HttpRequestNodeConfigDTO;
import vacademy.io.admin_core_service.features.workflow.entity.NodeTemplate;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpHelperUtils;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategy;
import vacademy.io.admin_core_service.features.workflow.engine.http.HttpRequestStrategyRegistry;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowExecutionLogger;

import vacademy.io.admin_core_service.features.workflow.enums.ExecutionLogStatus;
import vacademy.io.admin_core_service.features.workflow.enums.NodeType;
import vacademy.io.admin_core_service.features.workflow.dto.execution_log.HttpRequestExecutionDetails;
import vacademy.io.admin_core_service.features.workflow.util.LoggedValues;
import vacademy.io.common.logging.SentryLogger;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class HttpRequestNodeHandler implements NodeHandler {

    private final ObjectMapper objectMapper;
    private final HttpHelperUtils httpHelperUtils;
    private final HttpRequestStrategyRegistry strategyRegistry;
    private final WorkflowExecutionLogger executionLogger;

    @Override
    public boolean supports(String nodeType) {
        return "HTTP_REQUEST".equalsIgnoreCase(nodeType);
    }

    @Override
    public Map<String, Object> handle(Map<String, Object> context, String nodeConfigJson,
            Map<String, NodeTemplate> nodeTemplates, int countProcessed) {
        log.info("HttpRequestNodeHandler invoked.");

        // Dry-run check: skip actual HTTP calls but log the intent
        Boolean dryRun = (Boolean) context.getOrDefault("dryRun", false);
        if (Boolean.TRUE.equals(dryRun)) {
            log.info("[DRY RUN] HttpRequestNodeHandler - skipping actual HTTP request. Config: {}", nodeConfigJson);
            Map<String, Object> dryRunResult = new HashMap<>();
            dryRunResult.put("dryRun", true);
            dryRunResult.put("skipped", "http_request");
            dryRunResult.put("details", "HTTP request skipped in dry-run mode. Config: " + nodeConfigJson);
            return dryRunResult;
        }

        String workflowExecutionId = (String) context.get("executionId");
        String nodeId = (String) context.get("currentNodeId");

        // Start logging
        String logId = null;
        long startTime = System.currentTimeMillis();
        if (workflowExecutionId != null && nodeId != null) {
            logId = executionLogger.startNodeExecution(workflowExecutionId, nodeId, NodeType.HTTP_REQUEST,
                    context);
        }

        Map<String, Object> changes = new HashMap<>();
        String url = null;
        String method = null;
        Integer statusCode = null;
        String responseBody = null;

        HttpRequestNodeConfigDTO dto;
        try {
            dto = objectMapper.readValue(nodeConfigJson, HttpRequestNodeConfigDTO.class);
        } catch (Exception e) {
            log.error("Failed to parse node config JSON into DTO: {}", e.getMessage());
            SentryLogger.logError(e, "Failed to parse HTTP request node config", Map.of(
                    "workflow.execution.id", workflowExecutionId != null ? workflowExecutionId : "unknown",
                    "node.id", nodeId != null ? nodeId : "unknown",
                    "node.type", "HTTP_REQUEST",
                    "operation", "parseNodeConfig"));
            changes.put("error", "Invalid node config JSON");

            if (logId != null) {
                executionLogger.completeNodeExecution(logId, ExecutionLogStatus.FAILED, null,
                        "Invalid node config JSON");
            }
            return changes;
        }

        HttpRequestNodeConfigDTO.RequestConfig cfg = dto.getConfig();
        String resultKey = Optional.ofNullable(dto.getResultKey()).orElse("httpResult");
        resultKey = httpHelperUtils.evaluateSpel(resultKey, context, String.class, resultKey);

        if (cfg != null) {
            url = cfg.getUrl();
            method = cfg.getMethod();
        }

        try {
            if (StringUtils.hasText(cfg.getCondition())) {
                Boolean conditionResult = httpHelperUtils.evaluateSpel(cfg.getCondition(), context, Boolean.class,
                        false);
                if (conditionResult == null || !conditionResult) {
                    log.info("Condition '{}' evaluated to false or null, skipping execution.", cfg.getCondition());
                    changes.put(resultKey, Map.of("status", "skipped", "condition", cfg.getCondition()));

                    if (logId != null) {
                        HttpRequestExecutionDetails details = HttpRequestExecutionDetails.builder()
                                .inputContext(executionLogger.sanitizeContext(context))
                                .outputContext(executionLogger.sanitizeContext(changes))
                                .url(url)
                                .method(method)
                                .executionTimeMs(System.currentTimeMillis() - startTime)
                                .build();
                        executionLogger.completeNodeExecution(logId, ExecutionLogStatus.SKIPPED, details,
                                "Condition evaluated to false");
                    }
                    return changes;
                }
                log.info("Condition '{}' evaluated to true.", cfg.getCondition());
            }

            HttpRequestStrategy strategy = strategyRegistry.getStrategy(cfg.getRequestType());
            if (strategy == null) {
                log.error("No HTTP strategy found for requestType: {}", cfg.getRequestType());
                SentryLogger.logError(
                        new IllegalStateException("No HTTP strategy found for type: " + cfg.getRequestType()),
                        "HTTP request strategy not found", Map.of(
                                "workflow.execution.id", workflowExecutionId != null ? workflowExecutionId : "unknown",
                                "node.id", nodeId != null ? nodeId : "unknown",
                                "node.type", "HTTP_REQUEST",
                                "http.request.type", cfg.getRequestType() != null ? cfg.getRequestType() : "unknown",
                                "operation", "getHttpStrategy"));
                changes.put("error", "No HTTP strategy found for type: " + cfg.getRequestType());

                if (logId != null) {
                    executionLogger.completeNodeExecution(logId, ExecutionLogStatus.FAILED, null,
                            "No HTTP strategy found for type: " + cfg.getRequestType());
                }
                return changes;
            }

            Map<String, Object> responseResult = strategy.execute(context, cfg);

            changes.put(resultKey, responseResult);

            // Extract details for logging
            if (responseResult != null) {
                if (responseResult.containsKey("statusCode")) {
                    Object sc = responseResult.get("statusCode");
                    if (sc instanceof Integer)
                        statusCode = (Integer) sc;
                    else if (sc instanceof String)
                        try {
                            statusCode = Integer.parseInt((String) sc);
                        } catch (Exception ignored) {
                        }
                }
                if (responseResult.containsKey("body")) {
                    Object body = LoggedValues.withoutPasswords(responseResult.get("body"));
                    responseBody = body != null ? body.toString() : null;
                }
            }

            // The node fails when the strategy returned an error, or when the response matches the
            // node's failWhen (an API that answers an error with a 2xx).
            String failure = responseResult.containsKey("error")
                    ? String.valueOf(responseResult.get("error"))
                    : failWhenMatch(cfg.getFailWhen(), context, changes, responseResult);
            if (failure != null) {
                // It can quote the answer. The run goes on with the text as it is.
                String logged = LoggedValues.text(failure);
                log.error("HTTP request node failed: {}", logged);
                SentryLogger.SentryEventBuilder.error(new RuntimeException(logged))
                        .withMessage("HTTP request strategy execution failed")
                        .withTag("workflow.execution.id", workflowExecutionId != null ? workflowExecutionId : "unknown")
                        .withTag("node.id", nodeId != null ? nodeId : "unknown")
                        .withTag("node.type", "HTTP_REQUEST")
                        .withTag("http.url", url != null ? url : "unknown")
                        .withTag("http.method", method != null ? method : "unknown")
                        .withTag("http.request.type", cfg.getRequestType() != null ? cfg.getRequestType() : "unknown")
                        .withTag("http.status.code", statusCode != null ? statusCode.toString() : "unknown")
                        .withTag("operation", "executeHttpRequest")
                        .send();
                changes.put("error", responseResult.containsKey("error") ? responseResult.get("error") : failure);

                if (logId != null) {
                    HttpRequestExecutionDetails details = HttpRequestExecutionDetails.builder()
                            .inputContext(executionLogger.sanitizeContext(context))
                            .outputContext(executionLogger.sanitizeContext(changes))
                            .url(url)
                            .method(method)
                            .statusCode(statusCode)
                            .responseBody(responseBody)
                            .executionTimeMs(System.currentTimeMillis() - startTime)
                            .build();
                    executionLogger.completeNodeExecution(logId, ExecutionLogStatus.FAILED, details, failure);
                }
            } else {
                log.info("HTTP Request Node Success via strategy: {}", cfg.getRequestType());

                if (logId != null) {
                    HttpRequestExecutionDetails details = HttpRequestExecutionDetails.builder()
                            .inputContext(executionLogger.sanitizeContext(context))
                            .outputContext(executionLogger.sanitizeContext(changes))
                            .url(url)
                            .method(method)
                            .statusCode(statusCode)
                            .responseBody(responseBody)
                            .executionTimeMs(System.currentTimeMillis() - startTime)
                            .build();
                    executionLogger.completeNodeExecution(logId, ExecutionLogStatus.SUCCESS, details,
                            null);
                }
            }

        } catch (Exception e) {
            log.error("Error executing HttpRequestNodeHandler: {}", e.getMessage(), e);
            SentryLogger.SentryEventBuilder.error(e)
                    .withMessage("HTTP request node execution failed")
                    .withTag("workflow.execution.id", workflowExecutionId != null ? workflowExecutionId : "unknown")
                    .withTag("node.id", nodeId != null ? nodeId : "unknown")
                    .withTag("node.type", "HTTP_REQUEST")
                    .withTag("http.url", url != null ? url : "unknown")
                    .withTag("http.method", method != null ? method : "unknown")
                    .withTag("operation", "handleHttpRequestNode")
                    .send();
            changes.put(resultKey, Map.of("status", "error", "message", e.getMessage()));
            changes.put("error", "HttpRequestNodeHandler failed: " + e.getMessage());

            if (logId != null) {
                executionLogger.completeNodeExecution(logId, ExecutionLogStatus.FAILED, null,
                        e.getMessage());
            }
        }

        return changes;
    }

    /**
     * Evaluates the node's failWhen against the context as the next node will see it (this
     * node's result included). Returns the reason to log when it matches, otherwise null. An
     * expression that cannot be evaluated does not fail the node, as before failWhen was read.
     */
    String failWhenMatch(String failWhen, Map<String, Object> context, Map<String, Object> changes,
            Map<String, Object> responseResult) {
        if (!StringUtils.hasText(failWhen)) {
            return null;
        }
        Map<String, Object> view = new HashMap<>(context);
        view.putAll(changes);
        Object matched = httpHelperUtils.evaluateSpel(failWhen, view, Object.class, null);
        boolean failed = Boolean.TRUE.equals(matched)
                || (matched instanceof String s && "true".equalsIgnoreCase(s.trim()));
        if (!failed) {
            return null;
        }
        return "Response matched failWhen: " + describeBody(
                LoggedValues.withoutPasswords(responseResult != null ? responseResult.get("body") : null));
    }

    /** The API's own error text when the body carries one (Moodle: debuginfo, message, errorcode). */
    static String describeBody(Object body) {
        if (body instanceof Map<?, ?> map) {
            for (String key : new String[] {"debuginfo", "message", "error", "errorcode"}) {
                Object value = map.get(key);
                if (value != null && StringUtils.hasText(String.valueOf(value))) {
                    return truncate(String.valueOf(value));
                }
            }
        }
        return truncate(String.valueOf(body));
    }

    private static String truncate(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }
}