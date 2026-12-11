package vacademy.io.admin_core_service.features.telephony.whatsapp;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.common.auth.repository.ClientAuthenticationRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Hands a call's SDP offer to the voice bot (voice_bot_service/app/whatsapp_call.py). */
@Component
@Slf4j
public class WhatsAppCallBotClient {

    /** Each try may land on another bot process; a full one answers 503. */
    private static final int TRIES = 6;

    private final String baseUrl;
    private final String configuredSecret;
    private final String botClientName;
    private final ClientAuthenticationRepository clients;
    private final ObjectMapper mapper = new ObjectMapper();
    // HTTP/1.1 and a fresh connection per try, so a retry is balanced again.
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();

    public WhatsAppCallBotClient(
            @Value("${telephony.whatsapp-calls.bot-url:${VOICE_BOT_BASE_URL:}}") String baseUrl,
            @Value("${telephony.vacademy-ai.client-secret:}") String configuredSecret,
            @Value("${telephony.whatsapp-calls.bot-client-name:admin_core_service}") String botClientName,
            ClientAuthenticationRepository clients) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.configuredSecret = configuredSecret;
        this.botClientName = botClientName;
        this.clients = clients;
    }

    /** The SDP answer. Throws when no bot process could take the call. */
    public String offer(String corr, String agentId, String callId, String sdp, boolean record) {
        if (baseUrl.isEmpty()) throw new IllegalStateException("The voice bot is not configured on this server");
        String secret = secret();
        int lastStatus = 0;
        for (int i = 0; i < TRIES; i++) {
            try {
                HttpResponse<String> res = http.send(HttpRequest.newBuilder(
                                URI.create(baseUrl + "/internal/whatsapp/offer"))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("X-Voice-Bot-Token", secret)
                        .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of(
                                "corr", corr, "agent", agentId, "callId", callId, "sdp", sdp, "record", record))))
                        .build(), HttpResponse.BodyHandlers.ofString());
                lastStatus = res.statusCode();
                if (lastStatus == 200) {
                    String answer = mapper.readTree(res.body()).path("sdp").asText("");
                    if (!answer.isBlank()) return answer;
                }
                if (lastStatus != 503) break;
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while reaching the voice bot");
            } catch (java.io.IOException e) {
                throw new IllegalStateException("The voice bot could not be reached", e);
            }
        }
        throw new IllegalStateException(lastStatus == 503 ? "All AI lines are busy"
                : "The voice bot could not answer (" + lastStatus + ")");
    }

    /**
     * The secret the bot signs its own calls to us with. This deployment does not hold it as a
     * variable, but the row we check those calls against is in our database. (The bot signs as
     * admin_core_service: VOICE_BOT_CLIENT_NAME on its deployment.)
     */
    private String secret() {
        if (configuredSecret != null && !configuredSecret.isBlank()) return configuredSecret;
        List<String> stored = clients.findSecretKeys(botClientName);
        if (stored.isEmpty() || stored.get(0) == null || stored.get(0).isBlank()) {
            throw new IllegalStateException("No client secret is stored for " + botClientName);
        }
        return stored.get(0);
    }
}
