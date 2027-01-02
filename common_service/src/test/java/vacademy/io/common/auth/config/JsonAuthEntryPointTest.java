package vacademy.io.common.auth.config;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.firewall.RequestRejectedException;
import vacademy.io.common.auth.filter.PathFormFirewall;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A request that the request firewall refuses is sent to the container's error page, and the
 * sign-in rule answers that page here.
 */
class JsonAuthEntryPointTest {

    private static final String PLAIN = "/admin-core-service/v1/items/5";
    private static final String ESCAPED = "/admin-core-service/v1/items/%35";
    private static final String NO_CREDENTIALS = "{\"error\":\"UNAUTHENTICATED\","
            + "\"message\":\"No credentials were presented for a protected endpoint.\",\"path\":\"/error\"}";

    private static FakeResponse answerTo(FakeRequest request) throws Exception {
        FakeResponse response = new FakeResponse();
        HttpServletResponse out = response.proxy();
        new JsonAuthEntryPoint().commence(request.proxy(), out, null);
        out.getWriter().flush();
        return response;
    }

    /** The answer to the error page of a request the firewall refused. */
    private static FakeResponse errorPageAfterARefusal(PathFormFirewall firewall, FakeRequest request) throws Exception {
        assertThrows(RequestRejectedException.class, () -> firewall.getFirewalledRequest(request.proxy()), request.uri);
        request.uri = "/error";
        return answerTo(request);
    }

    private static FakeResponse errorPageAfterARefusal(PathFormFirewall firewall, String path) throws Exception {
        return errorPageAfterARefusal(firewall, new FakeRequest("GET", path));
    }

    @Test
    void theErrorPageOfARequestThePathFormRuleRefusedKeepsStatus400() throws Exception {
        PathFormFirewall firewall = new PathFormFirewall("enforce");

        FakeResponse refusedByDefault = errorPageAfterARefusal(firewall, PLAIN + ";x=1");
        assertEquals(403, refusedByDefault.status);
        assertEquals(NO_CREDENTIALS, refusedByDefault.bodyText());

        for (String path : new String[] { ESCAPED, "/%61dmin-core-service/v1/items/5",
                "/admin-core-service/v1/ite%6ds/5", "/admin-core-service/v1/ite%6Ds/5" }) {
            FakeResponse refusedByTheRule = errorPageAfterARefusal(firewall, path);
            assertEquals(400, refusedByTheRule.status, path);
            assertEquals(refusedByDefault.bodyText(), refusedByTheRule.bodyText(), path);
            assertEquals(refusedByDefault.contentType, refusedByTheRule.contentType, path);
        }

        // A request the rule only logged went on: a sign-in refusal of it is answered as before.
        FakeRequest logged = new FakeRequest("GET", ESCAPED);
        assertNotNull(new PathFormFirewall("log").getFirewalledRequest(logged.proxy()));
        FakeResponse escaped = answerTo(logged);
        FakeResponse plain = answerTo(new FakeRequest("GET", PLAIN));
        assertEquals(403, plain.status);
        assertEquals(403, escaped.status);
        assertEquals(plain.bodyText().replace(PLAIN, ESCAPED), escaped.bodyText());
    }

    @Test
    void aPathTheDefaultFirewallRefusesTooKeepsStatus400OnlyWhenTheRuleRefusedIt() throws Exception {
        // an escaped dot, and an escaped digit next to a ";parameter"
        for (String path : new String[] { "/admin-core-service/v1/items/a%2Eb", "/admin-core-service/v1/items/a%2eb",
                ESCAPED + ";x=1" }) {
            FakeResponse refusedByTheRule = errorPageAfterARefusal(new PathFormFirewall("enforce"), path);
            assertEquals(400, refusedByTheRule.status, path);
            assertEquals(NO_CREDENTIALS, refusedByTheRule.bodyText(), path);

            // in log mode it is the default firewall that refuses it, and the answer is as before
            FakeResponse refusedByDefault = errorPageAfterARefusal(new PathFormFirewall("log"), path);
            assertEquals(403, refusedByDefault.status, path);
            assertEquals(NO_CREDENTIALS, refusedByDefault.bodyText(), path);
        }
    }

    @Test
    void aCallerWithATokenGetsTheBodyOfARefusalOfTheDefaultFirewall() throws Exception {
        PathFormFirewall firewall = new PathFormFirewall("enforce");
        FakeResponse refusedByDefault = errorPageAfterARefusal(firewall,
                new FakeRequest("GET", PLAIN + ";x=1").header("Authorization", "Bearer abc.def.ghi"));
        FakeResponse refusedByTheRule = errorPageAfterARefusal(firewall,
                new FakeRequest("GET", ESCAPED).header("Authorization", "Bearer abc.def.ghi"));

        assertEquals(403, refusedByDefault.status);
        assertEquals(400, refusedByTheRule.status);
        assertEquals("{\"error\":\"ACCESS_DENIED\","
                + "\"message\":\"The presented token does not grant access to this endpoint.\",\"path\":\"/error\"}",
                refusedByDefault.bodyText());
        assertEquals(refusedByDefault.bodyText(), refusedByTheRule.bodyText());
    }
}
