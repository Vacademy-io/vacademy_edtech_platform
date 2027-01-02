package vacademy.io.common.tracing;

import io.sentry.CustomSamplingContext;
import io.sentry.SamplingContext;
import io.sentry.TransactionContext;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QuotaAwareTracesSamplerTest {

    private final QuotaAwareTracesSampler sampler = new QuotaAwareTracesSampler(0.25);

    private static SamplingContext http(String uri, Boolean parentSampled) {
        HttpServletRequest request = (HttpServletRequest) Proxy.newProxyInstance(
                QuotaAwareTracesSamplerTest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> "getRequestURI".equals(method.getName()) ? uri : null);
        CustomSamplingContext custom = new CustomSamplingContext();
        custom.set("request", request);
        TransactionContext tx = new TransactionContext("GET " + uri, "http.server");
        if (parentSampled != null) {
            tx.setParentSampled(parentSampled);
        }
        return new SamplingContext(tx, custom);
    }

    @Test
    void internalCallsAreNeverTraced_evenWithASampledParent() {
        assertEquals(0.0, sampler.sample(http("/auth-service/internal/user/user-details-list", null)));
        assertEquals(0.0, sampler.sample(http("/auth-service/v1/user/internal/create-user-or-get-existing", true)));
    }

    @Test
    void pollingEndpointsAreTracedAtOnePercent() {
        assertEquals(0.01, sampler.sample(http("/notification-service/v1/user-messages/user/u1/system-alerts", null)));
        assertEquals(0.01, sampler.sample(http("/media-service/public/get-public-url", null)));
        assertEquals(0.01, sampler.sample(http("/admin-core-service/institute/setting/v1/get", null)));
    }

    @Test
    void everythingElseKeepsTheServiceRate() {
        assertEquals(0.25, sampler.sample(http("/admin-core-service/v1/study-library/course-init", null)));
    }

    @Test
    void anIncomingTraceDecisionIsRespected() {
        assertEquals(1.0, sampler.sample(http("/admin-core-service/v1/study-library/course-init", true)));
        assertEquals(0.0, sampler.sample(http("/admin-core-service/v1/study-library/course-init", false)));
    }

    @Test
    void nonHttpWorkKeepsTheServiceRate() {
        SamplingContext job = new SamplingContext(new TransactionContext("WorkflowExecutionJob", "task"), null);
        assertEquals(0.25, sampler.sample(job));
    }

    @Test
    void aLowerServiceRateIsNotRaisedForPolling() {
        QuotaAwareTracesSampler low = new QuotaAwareTracesSampler(0.005);
        assertEquals(0.005, low.sample(http("/media-service/public/get-public-url", null)));
    }
}
