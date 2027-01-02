package vacademy.io.assessment_service.features.assessment.client;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * WebClient wrapper for ai_service {@code /paper-digitise/v1/*} (question paper PDF to
 * questions). Same base URL and shared internal-service token as
 * {@link AiServiceCopyCheckClient}; the institute travels in the request ({@code institute_id}
 * in the body of start, in the query of the job reads), which ai_service accepts from
 * internal callers only.
 *
 * <p>Nothing here logs or returns the token or the signed URLs it is handed.
 */
@Component
@Slf4j
public class PaperDigitiseClient {

    static final Duration START_TIMEOUT = Duration.ofSeconds(90);
    static final Duration POLL_TIMEOUT = Duration.ofSeconds(8);

    private final WebClient webClient;
    private final String internalToken;

    public PaperDigitiseClient(
            @Value("${ai.service.base.url:http://ai-service:8077}") String aiServiceBaseUrl,
            @Value("${internal.service.token:${ai.service.internal.token:}}") String internalToken) {
        this.internalToken = internalToken;
        // uvicorn is HTTP/1.1 only; see AiServiceCopyCheckClient.
        HttpClient jdkClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.webClient = WebClient.builder()
                .clientConnector(new JdkClientHttpConnector(jdkClient))
                .baseUrl(aiServiceBaseUrl.replaceAll("/$", "") + "/ai-service/paper-digitise/v1")
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    /** What to read. The URLs are short-lived signed GETs; they are never logged. */
    public record StartRequest(String pdfUrl, String answerKeyUrl, String instituteId, String title,
            Double expectedTotalMarks, String assessmentId) {
    }

    /** ai_service accepted the read: its task id, the pages it will read, and its estimate. */
    public record Started(String taskId, Integer pages, BigDecimal estimatedCredits) {
    }

    /**
     * A job as ai_service reports it. {@code result} is the digitised paper once COMPLETED.
     */
    public record Job(String taskId, String status, String statusMessage, JsonNode result) {
        public boolean completed() {
            return "COMPLETED".equalsIgnoreCase(status);
        }

        public boolean failed() {
            return "FAILED".equalsIgnoreCase(status) || "CANCELLED".equalsIgnoreCase(status);
        }
    }

    /** 402: the institute cannot afford the read. Nothing was started. */
    public static class InsufficientCreditsException extends RuntimeException {
        private final BigDecimal required;
        private final BigDecimal available;

        public InsufficientCreditsException(BigDecimal required, BigDecimal available) {
            super("ai_service refused the paper read: not enough credits");
            this.required = required;
            this.available = available;
        }

        public BigDecimal getRequired() {
            return required;
        }

        public BigDecimal getAvailable() {
            return available;
        }
    }

    /** 400: the PDF cannot be read; the message is worded for the person who uploaded it. */
    public static class RejectedException extends RuntimeException {
        public RejectedException(String message) {
            super(message);
        }
    }

    /** ai_service could not be asked or did not answer in time (the outcome is unknown). */
    public static class UnavailableException extends RuntimeException {
        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** ai_service has no such job. */
    public static class JobNotFoundException extends RuntimeException {
        public JobNotFoundException() {
            super("ai_service has no such paper job");
        }
    }

    /** POST /start. 402, 400 and unreachable are told apart; nothing else escapes. */
    public Started start(StartRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pdf_url", request.pdfUrl());
        body.put("institute_id", request.instituteId());
        if (request.answerKeyUrl() != null) {
            body.put("answer_key_url", request.answerKeyUrl());
        }
        if (request.title() != null) {
            body.put("title", request.title());
        }
        if (request.expectedTotalMarks() != null) {
            body.put("expected_total_marks", request.expectedTotalMarks());
        }
        if (request.assessmentId() != null) {
            body.put("assessment_id", request.assessmentId());
        }
        JsonNode response;
        try {
            response = webClient.post()
                    .uri("/start")
                    .header("X-Internal-Service-Token", internalToken)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .timeout(START_TIMEOUT)
                    .block();
        } catch (WebClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 402) {
                throw insufficient(e);
            }
            if (status == 400) {
                throw new RejectedException(detailText(e));
            }
            log.warn("[paper-read] ai_service start answered {}", status);
            throw new UnavailableException("ai_service answered " + status, null);
        } catch (RuntimeException e) {
            log.warn("[paper-read] ai_service start failed: {}", e.getClass().getSimpleName());
            throw new UnavailableException("ai_service start failed", e);
        }
        if (response == null || !response.hasNonNull("task_id")) {
            throw new UnavailableException("ai_service returned no task id", null);
        }
        JsonNode estimate = response.path("estimate");
        return new Started(response.get("task_id").asText(),
                response.path("pages").isNumber() ? response.get("pages").asInt() : null,
                estimate.path("estimated_credits").isNumber() ? estimate.get("estimated_credits").decimalValue() : null);
    }

    /** GET /jobs/{task_id}. */
    public Job job(String taskId, String instituteId) {
        return read(webClient.get()
                .uri(b -> b.path("/jobs/{taskId}").queryParam("institute_id", instituteId).build(taskId)));
    }

    /**
     * GET /jobs/for-assessment/{assessment_id}: the newest read started for the exam. Used
     * after a start whose outcome is unknown, to find out whether ai_service did start it.
     */
    public Optional<Job> jobForAssessment(String assessmentId, String instituteId) {
        try {
            return Optional.of(read(webClient.get().uri(b -> b.path("/jobs/for-assessment/{id}")
                    .queryParam("institute_id", instituteId).build(assessmentId))));
        } catch (JobNotFoundException e) {
            return Optional.empty();
        }
    }

    private Job read(WebClient.RequestHeadersSpec<?> spec) {
        JsonNode response;
        try {
            response = spec.header("X-Internal-Service-Token", internalToken)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .timeout(POLL_TIMEOUT)
                    .block();
        } catch (WebClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                throw new JobNotFoundException();
            }
            throw new UnavailableException("ai_service answered " + e.getStatusCode().value(), null);
        } catch (RuntimeException e) {
            throw new UnavailableException("ai_service job read failed", e);
        }
        if (response == null || !response.hasNonNull("status")) {
            throw new UnavailableException("ai_service returned no job status", null);
        }
        JsonNode result = response.get("result");
        return new Job(response.path("task_id").asText(null), response.get("status").asText(),
                response.path("status_message").isTextual() ? response.get("status_message").asText() : null,
                result == null || result.isNull() ? null : result);
    }

    private static InsufficientCreditsException insufficient(WebClientResponseException e) {
        BigDecimal required = null;
        BigDecimal available = null;
        try {
            JsonNode estimate = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(e.getResponseBodyAsString()).path("detail").path("estimate");
            if (estimate.path("estimated_credits").isNumber()) {
                required = estimate.get("estimated_credits").decimalValue();
            }
            if (estimate.path("current_balance").isNumber()) {
                available = estimate.get("current_balance").decimalValue();
            }
        } catch (Exception ignored) {
            // the 402 itself is what matters
        }
        return new InsufficientCreditsException(required, available);
    }

    private static String detailText(WebClientResponseException e) {
        try {
            JsonNode detail = new com.fasterxml.jackson.databind.ObjectMapper().readTree(e.getResponseBodyAsString())
                    .path("detail");
            if (detail.isTextual() && !detail.asText().isBlank()) {
                String text = detail.asText().trim();
                return text.length() > 300 ? text.substring(0, 300) : text;
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "The paper could not be read.";
    }
}
