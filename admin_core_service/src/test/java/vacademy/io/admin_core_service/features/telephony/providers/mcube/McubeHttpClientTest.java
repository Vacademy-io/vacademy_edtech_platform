package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderCredentials;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** What goes on the wire to MCUBE, and what must never reach the log. */
class McubeHttpClientTest {

    private static final String TOKEN = "secret-token-value";

    @Test
    void sendsTheTokenAsJsonButNeverLogsIt() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/Restmcube-api/outbound-calls", x -> {
            body.set(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            contentType.set(x.getRequestHeaders().getFirst("Content-Type"));
            auth.set(x.getRequestHeaders().getFirst("Authorization"));
            byte[] out = "{\"status\":\"succ\",\"callid\":\"42\"}".getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "application/json");
            x.sendResponseHeaders(200, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        server.start();

        Logger web = (Logger) LoggerFactory.getLogger("org.springframework.web");
        Level before = web.getLevel();
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        web.setLevel(Level.DEBUG); // what production runs with
        web.addAppender(logs);
        try {
            McubeHttpClient client = new McubeHttpClient();
            ReflectionTestUtils.setField(client, "requestTimeoutMs", 5000);
            client.init();
            ProviderCredentials creds = ProviderCredentials.builder()
                    .secrets(Map.of(McubeProviderDescriptor.API_TOKEN, TOKEN))
                    .config(Map.of(McubeProviderDescriptor.BASE_URL, "http://"
                            + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort()))
                    .build();

            assertThat(client.outboundCall(creds, "9000000001", "9000000002",
                    "https://crm.example/status?provider=MCUBE&corr=row-1", "row-1")).isEqualTo("42");
        } finally {
            web.detachAppender(logs);
            web.setLevel(before);
            server.stop(0);
        }

        JsonNode sent = new ObjectMapper().readTree(body.get());
        assertThat(sent.path("HTTP_AUTHORIZATION").asText()).isEqualTo(TOKEN);
        assertThat(sent.path("exenumber").asText()).isEqualTo("9000000001");
        assertThat(sent.path("custnumber").asText()).isEqualTo("9000000002");
        assertThat(sent.path("refurl").asText()).isEqualTo("https://crm.example/status?provider=MCUBE&corr=row-1");
        assertThat(sent.path("refid").asText()).isEqualTo("row-1");
        assertThat(contentType.get()).isEqualTo("application/json");
        assertThat(auth.get()).isEqualTo("Bearer " + TOKEN);

        // The DEBUG lines are there (so this test would notice a leak) but carry no secret.
        assertThat(logs.list).anyMatch(e -> e.getFormattedMessage().contains("Writing ["));
        assertThat(logs.list).noneMatch(e -> e.getFormattedMessage().contains(TOKEN)
                || e.getFormattedMessage().contains("9000000002"));
    }
}
