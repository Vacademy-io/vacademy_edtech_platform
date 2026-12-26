package vacademy.io.admin_core_service.features.catalogue_analytics.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.catalogue_analytics.dto.CatalogueEventRequest;
import vacademy.io.admin_core_service.features.catalogue_analytics.service.CatalogueAnalyticsRateLimiter;
import vacademy.io.admin_core_service.features.catalogue_analytics.service.CatalogueAnalyticsService;

/**
 * Public analytics beacon for catalogue sites. Unauthenticated by necessity —
 * it is called from a visitor's browser on a public marketing page.
 *
 * Consequences of that, handled here:
 *  - rate limited per IP and per institute (its own limiter; the lead limiter's
 *    8/minute would throttle a reader browsing a few pages)
 *  - always answers 204, even when rejected. A beacon must not leak whether a
 *    limit was hit, and sendBeacon ignores the body anyway.
 *  - identity is derived server-side, never accepted from the caller.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/catalogue-analytics")
public class PublicCatalogueAnalyticsController {

    @Autowired
    private CatalogueAnalyticsService service;

    @Autowired
    private CatalogueAnalyticsRateLimiter rateLimiter;

    @Autowired
    private ObjectMapper objectMapper;

    /** A real event is well under 2 KB; anything far larger is not one. */
    private static final int MAX_BODY_CHARS = 16_384;

    /**
     * The body is read as a String so a text/plain beacon is accepted, not only
     * application/json. The browsers send it as text/plain on purpose:
     * sendBeacon always sends cookies, and a JSON body on a cross-origin
     * credentialed request needs a CORS preflight that the wildcard origin of
     * this service fails, so Chrome dropped every event before sending it.
     * text/plain is CORS-safelisted, so there is no preflight. JSON is still
     * accepted for older cached bundles and non-browser callers.
     */
    @PostMapping("/event")
    public ResponseEntity<Void> record(@RequestBody(required = false) String raw,
                                       HttpServletRequest request) {
        CatalogueEventRequest body = parse(raw);
        String ip = clientIp(request);
        if (body != null && rateLimiter.tryAcquire(ip, body.getInstituteId())) {
            service.record(body, ip, request.getHeader("User-Agent"));
        }
        // 204 regardless: never tell a caller whether it was counted.
        return new ResponseEntity<>(HttpStatus.NO_CONTENT);
    }

    /** Malformed, empty or oversized bodies are dropped silently, like any rejected event. */
    private CatalogueEventRequest parse(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_BODY_CHARS) return null;
        try {
            return objectMapper.readValue(raw, CatalogueEventRequest.class);
        } catch (Exception e) {
            return null;
        }
    }

    /** Real client IP behind the ingress/CDN — XFF is a chain, take the first. */
    private String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        String real = request.getHeader("X-Real-IP");
        return (real != null && !real.isBlank()) ? real.trim() : request.getRemoteAddr();
    }
}
