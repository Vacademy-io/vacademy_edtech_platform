package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/** ai_service opens the files itself from their ids, so no link to a private paper leaves this call. */
@Component
public class DocumentReadClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(150);

    private final WebClient webClient;
    private final String internalToken;

    public DocumentReadClient(@Value("${ai.service.url:http://ai-service:8077}") String aiServiceUrl,
                              @Value("${internal.service.token:${ai.service.internal.token:}}") String internalToken) {
        this.internalToken = internalToken;
        // uvicorn speaks HTTP/1.1 only; the JDK client's h2c upgrade probe makes it drop the body.
        HttpClient jdkClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.webClient = WebClient.builder()
                .clientConnector(new JdkClientHttpConnector(jdkClient))
                .baseUrl(aiServiceUrl.replaceAll("/$", "") + "/ai-service")
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    public JsonNode read(Map<String, Object> body) {
        return webClient.post()
                .uri("/internal/documents/v1/read")
                .header("X-Internal-Service-Token", internalToken)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(TIMEOUT)
                .block();
    }
}
