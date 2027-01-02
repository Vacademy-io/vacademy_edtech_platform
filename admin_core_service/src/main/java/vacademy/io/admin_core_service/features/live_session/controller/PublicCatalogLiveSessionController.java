package vacademy.io.admin_core_service.features.live_session.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.ResponseEntity;
import vacademy.io.admin_core_service.features.catalog_api.CatalogApiEnvelope;
import vacademy.io.admin_core_service.features.catalog_api.CatalogApiException;
import vacademy.io.admin_core_service.features.catalog_api.auth.CatalogApiAuth;
import vacademy.io.admin_core_service.features.catalog_api.service.CatalogMediaResolver;
import vacademy.io.admin_core_service.features.live_session.service.PublicLiveSessionService;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Live classes and webinars an admin published to the course catalogue, on the public Catalogue
 * API: same base path, publishable key ({@code catalog:read}), origin lock, 60 s cache and error
 * shape as the course routes of {@code PublicCatalogApiController}. The institute is the one the
 * key belongs to.
 *
 * <pre>
 * GET /live-sessions    from, days (1-90, default 30), limit (1-50, default 20)
 * </pre>
 *
 * Each item is the public view of one upcoming occurrence (see {@link PublicLiveSessionService}):
 * {@code session_id, schedule_id, title, subject, description_text, starts_at, ends_at, timezone,
 * is_paid, price, currency, registration_url, join_url (always null), recorded, image_url}.
 */
@RestController
@RequestMapping("/admin-core-service/open/catalog/v1")
@RequiredArgsConstructor
public class PublicCatalogLiveSessionController implements CatalogApiEnvelope {

    private final CatalogApiAuth auth;
    private final PublicLiveSessionService service;
    private final CatalogMediaResolver mediaResolver;

    @GetMapping("/live-sessions")
    public ResponseEntity<Map<String, Object>> liveSessions(HttpServletRequest http) {
        var p = auth.authenticate(http, CatalogApiAuth.SCOPE_READ);
        PublicLiveSessionService.Query query;
        try {
            query = service.parse(p.instituteId(), http.getParameter("from"), http.getParameter("days"),
                    http.getParameter("limit"));
        } catch (IllegalArgumentException e) {
            throw new CatalogApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "invalid_request",
                    e.getMessage());
        }
        Map<String, Object> body = service.list(query, true);
        attachImageUrls(body, mediaResolver);
        return ResponseEntity.ok()
                .header("Cache-Control", "public, max-age=60")
                .header("Vary", "Origin, X-API-Key, Authorization")
                .body(body);
    }

    /**
     * Swaps each item's {@code cover_file_id} for a public {@code image_url} (null when it has
     * no cover or cannot be resolved), in place. Shared with the open website route.
     */
    @SuppressWarnings("unchecked")
    public static void attachImageUrls(Map<String, Object> body, CatalogMediaResolver resolver) {
        if (!(body.get("data") instanceof List<?> raw)) return;
        List<Map<String, Object>> items = (List<Map<String, Object>>) raw;
        Set<String> coverIds = new java.util.LinkedHashSet<>();
        for (Map<String, Object> m : items) {
            if (m.get("cover_file_id") instanceof String id && !id.isBlank()) coverIds.add(id);
        }
        Map<String, String> urls = Map.of();
        if (!coverIds.isEmpty() && resolver != null) {
            try {
                urls = resolver.resolve(coverIds);
            } catch (Exception ignored) {
                // a cover that cannot be resolved must never fail the listing
            }
        }
        for (Map<String, Object> m : items) {
            Object id = m.remove("cover_file_id");
            m.put("image_url", id instanceof String s ? urls.get(s) : null);
        }
    }
}
