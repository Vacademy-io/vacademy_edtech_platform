package vacademy.io.admin_core_service.features.workflow.engine.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.workflow.dto.HttpRequestNodeConfigDTO;
import vacademy.io.admin_core_service.features.workflow.engine.WorkflowRun;
import vacademy.io.admin_core_service.features.workflow.spel.SpelEvaluator;
import vacademy.io.admin_core_service.features.workflow.spel.WorkflowDateFunctions;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A workflow's request to a message filter says for which institute it asks: the workflow's own. */
class MessageFilterInstituteParameterTest {

    private static final String FILTERS = "http://notification-service:8076/notification-service/v1/combot/";
    private static final List<String> ALL = List.of("filter-adjacent-sequence", "filter-inactive-users",
            "filter-users-by-messages");

    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private final InternalHttpRequestStrategy requests = new InternalHttpRequestStrategy(new HttpHelperUtils(
            new SpelEvaluator(new WorkflowDateFunctions()), new ObjectMapper()), client);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(requests, "ownClientName", "admin_core_service");
        ReflectionTestUtils.setField(requests, "notificationServerBaseUrl", "http://notification-service:8076");
        ReflectionTestUtils.setField(requests, "authServerBaseUrl", "http://auth-service:8071");
        ReflectionTestUtils.setField(requests, "extraAllowedOrigins", "");
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any(), any(HttpHeaders.class)))
                .thenReturn(ResponseEntity.ok("[]"));
        WorkflowRun.set(new WorkflowRun("wf-1", "inst-1"));
    }

    @AfterEach
    void endTheRun() {
        WorkflowRun.set(null);
    }

    /** The address a node with this address and these query parameters calls. */
    private String called(String url, ObjectNode queryParams) {
        HttpRequestNodeConfigDTO.RequestConfig node = new HttpRequestNodeConfigDTO.RequestConfig();
        node.setRequestType("INTERNAL");
        node.setUrl("'" + url + "'");
        node.setMethod("POST");
        node.setQueryParams(queryParams);
        node.setBody(JsonNodeFactory.instance.objectNode().put("senderBusinessChannelId", "'channel-1'"));
        HttpRequestNodeConfigDTO.AuthenticationConfig signature = new HttpRequestNodeConfigDTO.AuthenticationConfig();
        signature.setClientName("'admin_core_service'");
        node.setAuthentication(signature);
        // A step may have put another institute on the context; the workflow's own row decides.
        Map<String, Object> context = new HashMap<>(Map.of("workflowId", "wf-1", "instituteId", "inst-2"));

        Map<String, Object> result = requests.execute(context, node);

        assertEquals(200, result.get("statusCode"), String.valueOf(result));
        ArgumentCaptor<String> address = ArgumentCaptor.forClass(String.class);
        verify(client).makeHmacRequest(anyString(), anyString(), address.capture(), anyString(), any(), any(HttpHeaders.class));
        clearInvocations(client);
        return address.getValue();
    }

    private static ObjectNode params() {
        return JsonNodeFactory.instance.objectNode();
    }

    @Test
    void everyFilterIsAskedForTheWorkflowsOwnInstitute() {
        for (String filter : ALL) {
            assertEquals(FILTERS + filter + "?instituteId=inst-1", called(FILTERS + filter, null));
            // Next to what the node gives, on the address and as parameters.
            assertEquals(FILTERS + filter + "?a=1&b=2&instituteId=inst-1",
                    called(FILTERS + filter + "?a=1", params().put("b", "'2'")));
        }
    }

    /** The address is the one that goes out without the parameter: no blank at its end, and its own path. */
    @Test
    void aBlankAtTheEndOfTheAddressIsNotSent() {
        for (String filter : ALL) {
            for (String end : List.of(" ", "\n", " \n ")) {
                assertEquals(FILTERS + filter + "?instituteId=inst-1", called(FILTERS + filter + end, null));
                assertEquals(FILTERS + filter + "?a=1&instituteId=inst-1", called(FILTERS + filter + "?a=1" + end, null));
                assertEquals(FILTERS + filter + "?a=1&b=2&instituteId=inst-1",
                        called(FILTERS + filter + "?a=1", params().put("b", "'2" + end + "'")));
            }
        }
    }

    @Test
    void theParameterStandsBeforeAFragment() {
        for (String filter : ALL) {
            assertEquals(FILTERS + filter + "?instituteId=inst-1#x", called(FILTERS + filter + "#x", null));
            assertEquals(FILTERS + filter + "?b=2&instituteId=inst-1#x",
                    called(FILTERS + filter, params().put("b", "'2#x'")));
        }
    }

    @Test
    void theInstituteTheNodeNamesStaysTheOnlyOne() {
        for (String filter : ALL) {
            assertEquals(FILTERS + filter + "?instituteId=inst-1",
                    called(FILTERS + filter, params().put("instituteId", "'inst-1'")));
            assertEquals(FILTERS + filter + "?instituteId=inst-1", called(FILTERS + filter + "?instituteId=inst-1", null));
        }
    }

    @Test
    void outsideARunAndForAWorkflowWithoutAnInstituteNothingIsAdded() {
        for (WorkflowRun run : new WorkflowRun[] {null, new WorkflowRun("wf-1", null)}) {
            WorkflowRun.set(run);
            for (String filter : ALL) {
                assertEquals(FILTERS + filter, called(FILTERS + filter, null));
            }
        }
    }

    /** The other calls of workflows are refused without it, so that nothing is filled in for them. */
    @Test
    void aUserListStaysARequestThatNamesItsInstituteItself() {
        HttpRequestNodeConfigDTO.RequestConfig node = new HttpRequestNodeConfigDTO.RequestConfig();
        node.setRequestType("INTERNAL");
        node.setUrl("'http://auth-service:8071/auth-service/internal/user/get-users-of-roles-of-institute'");
        node.setMethod("POST");
        HttpRequestNodeConfigDTO.AuthenticationConfig signature = new HttpRequestNodeConfigDTO.AuthenticationConfig();
        signature.setClientName("'admin_core_service'");
        node.setAuthentication(signature);
        Map<String, Object> result = requests.execute(new HashMap<>(Map.of("workflowId", "wf-1")), node);
        assertTrue(String.valueOf(result.get("error")).contains("the workflow's own institute"), result.toString());
        verifyNoInteractions(client);
        // The same address with the institute is called as it is.
        String list = "http://auth-service:8071/auth-service/internal/user/get-users-of-roles-of-institute?instituteId=inst-1";
        assertEquals(list, called(list, null));
    }
}
