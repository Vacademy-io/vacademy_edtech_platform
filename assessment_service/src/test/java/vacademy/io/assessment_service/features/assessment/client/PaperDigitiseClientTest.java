package vacademy.io.assessment_service.features.assessment.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The paper-digitise client against a local stand-in for ai_service (nothing leaves this machine). */
class PaperDigitiseClientTest {

    private HttpServer server;
    private PaperDigitiseClient client;
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastToken = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String reply = "{}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().toString());
            lastToken.set(exchange.getRequestHeaders().getFirst("X-Internal-Service-Token"));
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        client = new PaperDigitiseClient("http://127.0.0.1:" + server.getAddress().getPort() + "/", "s3cret-token");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void start_sends_the_internal_token_and_only_the_fields_that_are_set() throws Exception {
        reply = "{\"task_id\":\"task-9\",\"pages\":6,\"estimate\":{\"estimated_credits\":9.0,\"sufficient\":true}}";

        PaperDigitiseClient.Started started = client.start(new PaperDigitiseClient.StartRequest(
                "https://media.example/paper.pdf?sig=1", null, "inst-1", "Class X Science", 80.0, "exam-1"));

        assertThat(started.taskId()).isEqualTo("task-9");
        assertThat(started.pages()).isEqualTo(6);
        assertThat(started.estimatedCredits()).isEqualByComparingTo("9");
        assertThat(lastPath.get()).isEqualTo("/ai-service/paper-digitise/v1/start");
        assertThat(lastToken.get()).isEqualTo("s3cret-token");
        JsonNode body = new ObjectMapper().readTree(lastBody.get());
        assertThat(body.get("pdf_url").asText()).isEqualTo("https://media.example/paper.pdf?sig=1");
        assertThat(body.get("institute_id").asText()).isEqualTo("inst-1");
        assertThat(body.get("assessment_id").asText()).isEqualTo("exam-1");
        assertThat(body.get("title").asText()).isEqualTo("Class X Science");
        assertThat(body.get("expected_total_marks").asDouble()).isEqualTo(80.0);
        assertThat(body.has("answer_key_url")).isFalse();
    }

    @Test
    void start_passes_the_answer_key_url_when_there_is_one() throws Exception {
        reply = "{\"task_id\":\"t\"}";
        client.start(new PaperDigitiseClient.StartRequest("https://m/p", "https://m/k", "inst-1", null, null, null));
        JsonNode body = new ObjectMapper().readTree(lastBody.get());
        assertThat(body.get("answer_key_url").asText()).isEqualTo("https://m/k");
        assertThat(body.has("title")).isFalse();
        assertThat(body.has("expected_total_marks")).isFalse();
    }

    @Test
    void a_402_carries_what_the_read_needs_and_what_the_institute_has() {
        status = 402;
        reply = "{\"detail\":{\"message\":\"Top up\",\"estimate\":{\"estimated_credits\":12.0,\"current_balance\":3.5,\"sufficient\":false}}}";

        assertThatThrownBy(() -> client.start(new PaperDigitiseClient.StartRequest("u", null, "inst-1", null, null, null)))
                .isInstanceOfSatisfying(PaperDigitiseClient.InsufficientCreditsException.class, e -> {
                    assertThat(e.getRequired()).isEqualByComparingTo("12");
                    assertThat(e.getAvailable()).isEqualByComparingTo("3.5");
                });
    }

    @Test
    void a_400_is_a_rejected_pdf_with_ai_services_wording() {
        status = 400;
        reply = "{\"detail\":\"This PDF has 90 pages; a question paper of up to 60 pages can be digitised.\"}";

        assertThatThrownBy(() -> client.start(new PaperDigitiseClient.StartRequest("u", null, "inst-1", null, null, null)))
                .isInstanceOfSatisfying(PaperDigitiseClient.RejectedException.class,
                        e -> assertThat(e.getMessage()).startsWith("This PDF has 90 pages"));
    }

    @Test
    void a_server_error_a_missing_task_id_and_a_dead_server_are_all_unavailable() {
        PaperDigitiseClient.StartRequest request = new PaperDigitiseClient.StartRequest("u", null, "inst-1", null, null, null);
        status = 500;
        assertThatThrownBy(() -> client.start(request)).isInstanceOf(PaperDigitiseClient.UnavailableException.class);

        status = 200;
        reply = "{}";
        assertThatThrownBy(() -> client.start(request)).isInstanceOf(PaperDigitiseClient.UnavailableException.class);

        server.stop(0);
        assertThatThrownBy(() -> client.start(request)).isInstanceOf(PaperDigitiseClient.UnavailableException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("s3cret"));
    }

    @Test
    void job_reads_the_status_and_the_digitised_result_for_the_institute() {
        reply = "{\"task_id\":\"task-9\",\"status\":\"COMPLETED\",\"status_message\":null,\"result\":{\"questions\":[],\"credits_charged\":4.0}}";

        PaperDigitiseClient.Job job = client.job("task-9", "inst-1");

        assertThat(lastPath.get()).isEqualTo("/ai-service/paper-digitise/v1/jobs/task-9?institute_id=inst-1");
        assertThat(lastToken.get()).isEqualTo("s3cret-token");
        assertThat(job.completed()).isTrue();
        assertThat(job.failed()).isFalse();
        assertThat(job.taskId()).isEqualTo("task-9");
        assertThat(job.result().get("credits_charged").asDouble()).isEqualTo(4.0);
        assertThat(job.statusMessage()).isNull();
    }

    @Test
    void a_running_and_a_failed_job_are_told_apart() {
        reply = "{\"task_id\":\"t\",\"status\":\"PROGRESS\",\"status_message\":\"Reading page 2\"}";
        PaperDigitiseClient.Job running = client.job("t", "inst-1");
        assertThat(running.completed()).isFalse();
        assertThat(running.failed()).isFalse();
        assertThat(running.result()).isNull();

        reply = "{\"task_id\":\"t\",\"status\":\"FAILED\",\"status_message\":\"No questions could be read from this PDF.\"}";
        PaperDigitiseClient.Job failed = client.job("t", "inst-1");
        assertThat(failed.failed()).isTrue();
        assertThat(failed.statusMessage()).startsWith("No questions");
    }

    @Test
    void an_unknown_job_is_not_found_and_a_server_error_is_unavailable() {
        status = 404;
        reply = "{\"detail\":\"Job not found\"}";
        assertThatThrownBy(() -> client.job("nope", "inst-1")).isInstanceOf(PaperDigitiseClient.JobNotFoundException.class);
        assertThat(client.jobForAssessment("exam-1", "inst-1")).isEqualTo(Optional.empty());
        assertThat(lastPath.get()).isEqualTo("/ai-service/paper-digitise/v1/jobs/for-assessment/exam-1?institute_id=inst-1");

        status = 503;
        assertThatThrownBy(() -> client.job("t", "inst-1")).isInstanceOf(PaperDigitiseClient.UnavailableException.class);
    }
}
