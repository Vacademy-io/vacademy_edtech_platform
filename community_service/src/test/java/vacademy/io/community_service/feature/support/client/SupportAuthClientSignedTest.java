package vacademy.io.community_service.feature.support.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Both lookups carry this service's name and secret, and still go out when the secret cannot be read. */
class SupportAuthClientSignedTest {

    private static final String USERS = "[{\"id\":\"u-1\",\"email\":\"a@example.com\",\"full_name\":\"A\"}]";

    private final RestTemplate restTemplate = new RestTemplate();
    private final MockRestServiceServer server = MockRestServiceServer.createServer(restTemplate);
    private final HmacUtils hmacUtils = mock(HmacUtils.class);
    private final SupportAuthClient client = new SupportAuthClient();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(client, "restTemplate", restTemplate);
        ReflectionTestUtils.setField(client, "hmacUtils", hmacUtils);
        ReflectionTestUtils.setField(client, "clientName", "community_service");
        ReflectionTestUtils.setField(client, "authServerBaseUrl", "http://auth");
    }

    @Test
    void bothLookupsAreSigned() {
        when(hmacUtils.retrieveSecretKeyFromDatabase("community_service")).thenReturn("s");
        for (HttpMethod m : new HttpMethod[]{HttpMethod.GET, HttpMethod.POST}) {
            server.expect(method(m)).andExpect(header("clientName", "community_service"))
                    .andExpect(header("Signature", "s")).andRespond(withSuccess(USERS, MediaType.APPLICATION_JSON));
        }
        assertEquals(1, client.findByInstituteAndRole("inst", "ADMIN").size());
        assertEquals("a@example.com", client.findById("u-1").getEmail());
        server.verify();
    }

    @Test
    void anUnreadableSecretDoesNotStopTheLookup() {
        when(hmacUtils.retrieveSecretKeyFromDatabase("community_service")).thenThrow(new IllegalStateException("db"));
        server.expect(method(HttpMethod.GET)).andExpect(headerDoesNotExist("Signature"))
                .andRespond(withSuccess(USERS, MediaType.APPLICATION_JSON));
        assertEquals(1, client.findByInstituteAndRole("inst", "ADMIN").size());
    }
}
