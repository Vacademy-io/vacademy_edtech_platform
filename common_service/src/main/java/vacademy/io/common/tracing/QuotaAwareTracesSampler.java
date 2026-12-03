package vacademy.io.common.tracing;

import io.sentry.CustomSamplingContext;
import io.sentry.SamplingContext;
import io.sentry.SentryOptions;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Decides which requests become Sentry performance traces, for every service (the Sentry
 * Spring Boot starter picks up any {@link SentryOptions.TracesSamplerCallback} bean and then
 * uses it instead of {@code sentry.traces-sample-rate}).
 *
 * Why: the monthly span quota (~5M) ran out around the 10th of every month, leaving no traces
 * for the rest of it. Two kinds of request were ~75% of the volume and told us little:
 * <ul>
 *   <li>service-to-service {@code /internal/} calls (user-details-list, internal/user,
 *       create-user-or-get-existing, ...) -- the calling request's own trace already
 *       times them as outbound HTTP spans, so they are never traced on their own;</li>
 *   <li>endpoints every open tab polls or every page calls (alerts, unread counts, public
 *       media URLs, institute settings, domain routing) -- kept at 1%, still plenty for
 *       latency percentiles.</li>
 * </ul>
 * Everything else keeps the service's configured {@code sentry.traces-sample-rate}, and an
 * incoming trace's sampling decision is respected so distributed traces stay whole.
 */
@Component
public class QuotaAwareTracesSampler implements SentryOptions.TracesSamplerCallback {

    /** Share of high-frequency polling requests that are traced. */
    static final double HIGH_FREQUENCY_RATE = 0.01;

    private static final List<String> HIGH_FREQUENCY_PATHS = List.of(
            "/system-alerts",
            "/unread-count",
            "/get-public-url",
            "/institute/setting/v1/get",
            "/live-and-upcoming",
            "/domain-routing/v1/resolve",
            "/actuator",
            "/health");

    private final double baseRate;

    public QuotaAwareTracesSampler(@Value("${sentry.traces-sample-rate:0.1}") double baseRate) {
        this.baseRate = baseRate;
    }

    @Override
    public Double sample(SamplingContext samplingContext) {
        String path = requestPath(samplingContext);
        if (path != null && path.contains("/internal/")) {
            return 0.0;
        }
        Boolean parentSampled = samplingContext.getTransactionContext().getParentSampled();
        if (parentSampled != null) {
            return parentSampled ? 1.0 : 0.0;
        }
        if (path != null && HIGH_FREQUENCY_PATHS.stream().anyMatch(path::contains)) {
            return Math.min(baseRate, HIGH_FREQUENCY_RATE);
        }
        return baseRate;
    }

    /** The servlet request the Sentry tracing filter passes as "request"; null for non-HTTP work. */
    static String requestPath(SamplingContext samplingContext) {
        CustomSamplingContext custom = samplingContext.getCustomSamplingContext();
        if (custom == null) {
            return null;
        }
        Object request = custom.get("request");
        return request instanceof HttpServletRequest http ? http.getRequestURI() : null;
    }
}
