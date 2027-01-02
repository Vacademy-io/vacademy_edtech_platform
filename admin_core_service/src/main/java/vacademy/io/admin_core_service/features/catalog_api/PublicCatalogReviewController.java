package vacademy.io.admin_core_service.features.catalog_api;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.catalog_api.auth.CatalogApiAuth;
import vacademy.io.admin_core_service.features.catalog_api.service.CatalogReviewService;

import java.util.Map;

/**
 * The approved reviews of one course on the public Catalogue API: same base path, publishable key
 * ({@code catalog:read}), origin lock, 60 s cache and error shape as the course routes of
 * {@link PublicCatalogApiController}. The institute is the one the key belongs to.
 *
 * <pre>
 * GET /courses/{id}/reviews    page (from 1, default 1), page_size (1-100, default 20)
 * </pre>
 *
 * Answer: {@code course_id}, {@code summary {average_rating, review_count, star_percents}},
 * {@code data [{id, rating, text, reviewer_name, created_at}]} newest first, and
 * {@code page, page_size, total, has_more} (see {@link CatalogReviewService}).
 */
@RestController
@RequestMapping(PublicCatalogApiController.PREFIX)
@RequiredArgsConstructor
public class PublicCatalogReviewController implements CatalogApiEnvelope {

    private final CatalogApiAuth auth;
    private final CatalogReviewService reviews;

    @GetMapping("/courses/{id}/reviews")
    public ResponseEntity<Map<String, Object>> reviews(HttpServletRequest http, @PathVariable("id") String id) {
        var p = auth.authenticate(http, CatalogApiAuth.SCOPE_READ);
        int page = PublicCatalogApiController.intParam("page", http.getParameter("page"), 1);
        int size = PublicCatalogApiController.intParam("page_size", http.getParameter("page_size"),
                CatalogReviewService.DEFAULT_PAGE_SIZE);
        return ResponseEntity.ok()
                .header("Cache-Control", "public, max-age=60")
                .header("Vary", "Origin, X-API-Key, Authorization")
                .body(reviews.reviews(p.instituteId(), id, page, size));
    }
}
