package vacademy.io.common.core.cors;

import org.junit.jupiter.api.Test;
import vacademy.io.common.testsupport.ServletFakes.FakeRequest;
import vacademy.io.common.testsupport.ServletFakes.FakeResponse;
import vacademy.io.common.testsupport.ServletFakes.RecordingChain;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StagedCorsFilterTest {

    /** Policy whose institute-domain lookup answers from a fixed host instead of admin-core. */
    static PlatformOriginPolicy policy(boolean allowLocalhost, String routedHost, AtomicInteger lookups) {
        return new PlatformOriginPolicy("http://admin-core.test", null, null, allowLocalhost) {
            @Override
            boolean rowExists(String domain, String subdomain) {
                lookups.incrementAndGet();
                return routedHost.equals(subdomain + "." + domain) || ("*".equals(subdomain) && routedHost.equals(domain));
            }
        };
    }

    static PlatformOriginPolicy policy() {
        return policy(false, "student.example-institute.com", new AtomicInteger());
    }

    private static FakeResponse run(StagedCorsFilter filter, String origin, RecordingChain chain) throws Exception {
        FakeRequest request = new FakeRequest("GET", "/community-service/v1/x");
        if (origin != null) {
            request.header("Origin", origin);
        }
        FakeResponse response = new FakeResponse();
        filter.doFilter(request.proxy(), response.proxy(), chain);
        return response;
    }

    @Test
    void platformAndBrandDomainsAreAllowed() {
        PlatformOriginPolicy p = policy();
        assertEquals(Optional.of(true), p.quickDecision("https://dash.vacademy.io"));
        assertEquals(Optional.of(true), p.quickDecision("https://vacademy.io"));
        assertEquals(Optional.of(true), p.quickDecision("https://app.voomsales.com"));
        assertEquals(Optional.of(true), p.quickDecision("https://telleo.ai"));
        assertEquals(Optional.of(true), p.quickDecision("https://DASH.VACADEMY.IO."));
    }

    @Test
    void lookalikesHttpAndJunkAreRefused() {
        PlatformOriginPolicy p = policy();
        // Not platform hosts, so they go to the institute-domain lookup, which does not know them.
        assertFalse(p.isAllowed("https://evilvacademy.io"));
        assertFalse(p.isAllowed("https://vacademy.io.evil.com"));
        assertEquals(Optional.of(false), p.quickDecision("http://dash.vacademy.io"));
        assertEquals(Optional.of(false), p.quickDecision("null"));
        assertEquals(Optional.of(false), p.quickDecision("https://user@dash.vacademy.io"));
    }

    @Test
    void instituteCustomDomainsComeFromTheDomainLookupAndAreCached() {
        AtomicInteger lookups = new AtomicInteger();
        PlatformOriginPolicy p = policy(false, "student.example-institute.com", lookups);
        assertEquals(Optional.empty(), p.quickDecision("https://student.example-institute.com"));
        assertTrue(p.isAllowed("https://student.example-institute.com"));
        int afterFirst = lookups.get();
        assertTrue(p.isAllowed("https://student.example-institute.com"));
        assertEquals(afterFirst, lookups.get());
        assertEquals(Optional.of(true), p.quickDecision("https://student.example-institute.com"));
        assertFalse(p.isAllowed("https://other.example.org"));
    }

    @Test
    void appShellOriginsAreAllowedButDevServersOnlyWithTheFlag() {
        PlatformOriginPolicy p = policy();
        assertEquals(Optional.of(true), p.quickDecision("capacitor://localhost"));
        assertEquals(Optional.of(true), p.quickDecision("https://localhost"));
        assertEquals(Optional.of(false), p.quickDecision("http://localhost:5173"));
        assertEquals(Optional.of(false), p.quickDecision("http://127.0.0.1:3000"));
        PlatformOriginPolicy dev = policy(true, "x.example.com", new AtomicInteger());
        assertEquals(Optional.of(true), dev.quickDecision("http://localhost:5173"));
    }

    @Test
    void logModeLetsEverythingThrough() throws Exception {
        StagedCorsFilter filter = new StagedCorsFilter(policy(), "log");
        assertFalse(filter.isEnforcing());
        RecordingChain chain = new RecordingChain();
        FakeResponse response = run(filter, "https://attacker.example", chain);
        assertTrue(chain.called);
        assertEquals(200, response.status);
    }

    @Test
    void enforceModeRefusesUnknownOriginsOnly() throws Exception {
        StagedCorsFilter filter = new StagedCorsFilter(policy(), "enforce");
        assertTrue(filter.isEnforcing());

        RecordingChain refusedChain = new RecordingChain();
        FakeResponse refused = run(filter, "https://attacker.example", refusedChain);
        assertFalse(refusedChain.called);
        assertEquals(403, refused.status);

        RecordingChain allowedChain = new RecordingChain();
        run(filter, "https://dash.vacademy.io", allowedChain);
        assertTrue(allowedChain.called);

        RecordingChain customChain = new RecordingChain();
        run(filter, "https://student.example-institute.com", customChain);
        assertTrue(customChain.called);

        RecordingChain noOriginChain = new RecordingChain();
        run(filter, null, noOriginChain);
        assertTrue(noOriginChain.called);
    }

    @Test
    void unknownModeMeansLog() {
        assertFalse(new StagedCorsFilter(policy(), null).isEnforcing());
        assertFalse(new StagedCorsFilter(policy(), "strict").isEnforcing());
    }

    @Test
    void loggedValuesAreOneBoundedLine() {
        assertEquals("a_b", StagedCorsFilter.clean("a\r\nb"));
        assertEquals(200, StagedCorsFilter.clean("x".repeat(500)).length());
    }
}
