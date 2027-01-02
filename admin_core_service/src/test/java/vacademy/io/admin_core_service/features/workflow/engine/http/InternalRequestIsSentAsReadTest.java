package vacademy.io.admin_core_service.features.workflow.engine.http;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import vacademy.io.admin_core_service.features.workflow.dto.HttpRequestNodeConfigDTO;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * An INTERNAL request goes out as the address its rule has read. The client utility is the real one
 * here, and the receiver behind it is a stand-in that fails the test for a request nobody expects.
 */
class InternalRequestIsSentAsReadTest {

    private static final String LIST =
            "http://auth-service:8071/auth-service/internal/user/get-users-of-roles-of-institute";

    private final InternalClientUtils client = new InternalClientUtils();
    private final InternalHttpRequestStrategy strategy = new InternalHttpRequestStrategy(
            new HttpHelperUtils(new SpelEvaluator(new WorkflowDateFunctions()), new ObjectMapper()), client);
    private final Logger logger = (Logger) LoggerFactory.getLogger(InternalHttpRequestStrategy.class);
    private final List<Logger> expressions = List.of((Logger) LoggerFactory.getLogger(SpelEvaluator.class),
            (Logger) LoggerFactory.getLogger(HttpHelperUtils.class));
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private MockRestServiceServer receiver;

    @BeforeEach
    void setUp() {
        HmacUtils signatures = mock(HmacUtils.class);
        when(signatures.retrieveSecretKeyFromDatabase(anyString())).thenReturn("signature");
        ReflectionTestUtils.setField(client, "hmacUtils", signatures);
        receiver = MockRestServiceServer
                .bindTo((RestTemplate) ReflectionTestUtils.getField(client, "restTemplate")).build();
        ReflectionTestUtils.setField(strategy, "ownClientName", "admin_core_service");
        ReflectionTestUtils.setField(strategy, "authServerBaseUrl", "http://auth-service:8071");
        ReflectionTestUtils.setField(strategy, "extraAllowedOrigins", "");
        logs.start();
        logger.setLevel(Level.WARN);
        logger.addAppender(logs);
        logger.setAdditive(false);
        expressions.forEach(each -> each.setLevel(Level.OFF));
        WorkflowRun.set(new WorkflowRun("wf-1", "inst-1"));
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setAdditive(true);
        logger.setLevel(null);
        expressions.forEach(each -> each.setLevel(null));
        WorkflowRun.set(null);
    }

    private Map<String, Object> send(String url, String parameter, String value) {
        HttpRequestNodeConfigDTO.RequestConfig cfg = new HttpRequestNodeConfigDTO.RequestConfig();
        cfg.setRequestType("INTERNAL");
        cfg.setUrl(url);
        cfg.setMethod("POST");
        HttpRequestNodeConfigDTO.AuthenticationConfig auth = new HttpRequestNodeConfigDTO.AuthenticationConfig();
        auth.setClientName("admin_core_service");
        cfg.setAuthentication(auth);
        if (parameter != null) {
            cfg.setQueryParams(JsonNodeFactory.instance.objectNode().put(parameter, value));
        }
        return strategy.execute(new HashMap<>(), cfg);
    }

    private List<String> notAllowedLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("WORKFLOW_INTERNAL_CALL_NOT_ALLOWED")).toList();
    }

    @Test
    void theInstituteReadIsTheOneThatIsSent() {
        // A parameter without a name of its own goes out as the pair its value holds.
        for (String parameter : List.of("", "=", "x&", "&")) {
            for (String address : List.of(LIST, LIST + "?institute%49d=inst-1", LIST + "?instituteId=inst-1")) {
                Map<String, Object> result = send(address, parameter, "instituteId=inst-2");
                assertTrue(String.valueOf(result.get("error")).contains("the workflow's own institute"),
                        address + " \"" + parameter + "\" -> " + result);
            }
        }
        assertEquals(12, notAllowedLines().size(), notAllowedLines().toString());
    }

    @Test
    void theOwnInstituteArrivesAsItIsWritten() {
        receiver.expect(ExpectedCount.times(3), requestTo(LIST + "?instituteId=inst-1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        assertEquals(200, send(LIST, "instituteId", "inst-1").get("statusCode"));
        assertEquals(200, send(LIST + "?instituteId=inst-1", null, null).get("statusCode"));
        assertEquals(200, send(LIST + "?instituteId=inst-1 ", null, null).get("statusCode"));
        receiver.verify();
        assertEquals(List.of(), notAllowedLines());
    }

    @Test
    void aBlankAtTheEndLeavesTheAnswerAndTheLineAsTheyAre() {
        for (String end : List.of("", " ", "\n")) {
            Map<String, Object> result = send("http://auth-service:8071/auth-service/people" + end, null, null);
            assertTrue(String.valueOf(result.get("error")).contains("not among the calls open to workflows"),
                    result.toString());
        }
        assertEquals(3, notAllowedLines().size(), notAllowedLines().toString());

        ReflectionTestUtils.setField(strategy, "callsMode", "log");
        receiver.expect(ExpectedCount.once(), requestTo("http://auth-service:8071/auth-service/people?a=b"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        assertEquals(200, send("http://auth-service:8071/auth-service/people?a=b ", null, null).get("statusCode"));
        receiver.verify();
        assertEquals(4, notAllowedLines().size(), notAllowedLines().toString());
    }

    @Test
    void anEscapeDoesNotArriveAsTheCharacterItStandsFor() {
        List<URI> sent = new ArrayList<>();
        receiver.expect(ExpectedCount.once(), request -> sent.add(request.getURI()))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        assertEquals(200, send(LIST + "?instituteId=inst-1", "institute%4eame", "a%2Cb").get("statusCode"));
        assertEquals(List.of("inst-1"), read(sent.get(0), "instituteId"));
        assertEquals(List.of(), read(sent.get(0), "instituteName"), sent.toString());
        // The own id with an escape in it is another text for the receiver, and is not sent.
        assertTrue(String.valueOf(send(LIST + "?instituteId=inst%2D1", null, null).get("error"))
                .contains("the workflow's own institute"));
    }

    /** What a receiver reads from the query: names and values decoded once. */
    private static List<String> read(URI sent, String name) {
        List<String> values = new ArrayList<>();
        for (String pair : (sent.getRawQuery() == null ? "" : sent.getRawQuery()).split("&")) {
            int eq = pair.indexOf('=');
            if (name.equals(URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8))) {
                values.add(eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return values;
    }

    @Test
    void whateverTheAddressLooksLikeTheReceiverReadsTheOwnInstitute() {
        List<URI> sent = new ArrayList<>();
        receiver.expect(ExpectedCount.manyTimes(), request -> sent.add(request.getURI()))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        String own = "instituteId=inst-1";
        String[] parts = {own, own, own, own, "&", "&", "&", "&", "&", "&", "note=x", "note=x", "instituteId=inst-2",
                "institute%49d=inst-1", "%69nstituteId=inst-2", "instituteId", "institute%49d", "inst-1", "inst-2",
                "inst%2D1", "=", "=", "==", "?", "#", ";", "%3D", "%26", "%", "+", " ", "\n", "/", "a", "{a}", "\\", ","};
        Random random = new Random(7);
        for (int i = 0; i < 40_000; i++) {
            send(LIST + "?" + some(parts, random), random.nextBoolean() ? some(parts, random) : null, some(parts, random));
        }
        for (URI uri : sent) {
            assertEquals("/auth-service/internal/user/get-users-of-roles-of-institute", uri.getPath(), uri.toString());
            assertEquals(List.of("inst-1"), read(uri, "instituteId"), uri.toString());
        }
        assertTrue(sent.size() > 1_000, "only " + sent.size() + " were sent, too few to say anything");
    }

    private static String some(String[] parts, Random random) {
        StringBuilder text = new StringBuilder();
        for (int n = random.nextInt(6); n > 0; n--) {
            text.append(parts[random.nextInt(parts.length)]);
        }
        return text.toString();
    }
}
