package vacademy.io.admin_core_service.features.live_class_api;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.catalog_api.auth.CatalogApiAuth;
import vacademy.io.admin_core_service.features.institute_api.dto.ApiKeyVerifyResponse;
import vacademy.io.admin_core_service.features.institute_api.service.ApiKeySecrets;
import vacademy.io.admin_core_service.features.institute_api.service.InstituteApiKeyService;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authenticates a Live Classes API request and enforces its per-key rate limit.
 *
 * <p>Keys: {@code vak_class_…} (product {@code live_classes}), sent as {@code X-API-Key: <key>}
 * or {@code Authorization: Bearer <key>}. Secret: a key opens every recording of its institute,
 * so it belongs on the institute's server, never in a page or an app. The institute always
 * comes from the key, never from the request. Verified on every call, so a revoked key stops
 * at once.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiveClassApiAuth {

    /** Requests per key per minute, per pod. */
    static final int REQUESTS_PER_MINUTE = 120;

    private final InstituteApiKeyService instituteApiKeyService;

    private final Map<String, long[]> windows = new ConcurrentHashMap<>();

    public record Principal(String instituteId, String keyId) {
    }

    public Principal authenticate(HttpServletRequest request, String requiredScope) {
        String key = presentedKey(request);
        if (key == null) {
            throw new LiveClassApiException(HttpStatus.UNAUTHORIZED, "missing_api_key",
                    "Send your API key in the X-API-Key header (or Authorization: Bearer).");
        }
        if (!key.startsWith(ApiKeySecrets.LIVE_CLASSES_KEY_PREFIX)) {
            throw new LiveClassApiException(HttpStatus.UNAUTHORIZED, "invalid_api_key",
                    "This is not a Recordings API key. These keys start with "
                            + ApiKeySecrets.LIVE_CLASSES_KEY_PREFIX + ".");
        }
        Optional<ApiKeyVerifyResponse> verified;
        try {
            verified = instituteApiKeyService.verify(ApiKeySecrets.sha256Hex(key), clientIp(request));
        } catch (RuntimeException e) {
            log.warn("live-class-api: key verification failed: {}", e.getMessage());
            throw new LiveClassApiException(HttpStatus.SERVICE_UNAVAILABLE, "auth_unavailable",
                    "Could not verify the API key right now. Retry shortly.", null, 5);
        }
        ApiKeyVerifyResponse v = verified.orElseThrow(() -> new LiveClassApiException(HttpStatus.UNAUTHORIZED,
                "invalid_api_key", "This API key is invalid, revoked or expired."));
        if (v.products() == null || !v.products().contains(InstituteApiKeyService.PRODUCT_LIVE_CLASSES)) {
            throw new LiveClassApiException(HttpStatus.FORBIDDEN, "product_not_enabled",
                    "This API key is not a Recordings API key.");
        }
        if (v.scopes() == null || !v.scopes().contains(requiredScope)) {
            throw new LiveClassApiException(HttpStatus.FORBIDDEN, "insufficient_scope",
                    "This API key does not have the " + requiredScope + " scope.",
                    Map.of("required_scope", requiredScope), null);
        }
        rateLimit(v.keyId());
        return new Principal(v.instituteId(), v.keyId());
    }

    /** Fixed one-minute window per key. In memory, per pod: a guard rail, not billing. */
    void rateLimit(String keyId) {
        long minute = System.currentTimeMillis() / 60_000L;
        long[] w = windows.compute(keyId, (k, prev) -> prev == null || prev[0] != minute
                ? new long[]{minute, 1} : new long[]{minute, prev[1] + 1});
        if (windows.size() > 10_000) windows.entrySet().removeIf(e -> e.getValue()[0] < minute);
        if (w[1] > REQUESTS_PER_MINUTE) {
            int retry = (int) Math.max(1, 60 - (System.currentTimeMillis() / 1000L) % 60);
            throw new LiveClassApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                    "Too many requests for this API key (limit " + REQUESTS_PER_MINUTE + " per minute).",
                    Map.of("limit_per_minute", REQUESTS_PER_MINUTE), retry);
        }
    }

    static String presentedKey(HttpServletRequest request) {
        String key = request.getHeader("X-API-Key");
        if (key == null || key.isBlank()) {
            String auth = request.getHeader("Authorization");
            if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) key = auth.substring(7);
        }
        return key == null || key.isBlank() ? null : key.trim();
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = CatalogApiAuth.networkClientIp(request);
        return ip != null ? ip : request.getRemoteAddr();
    }
}
