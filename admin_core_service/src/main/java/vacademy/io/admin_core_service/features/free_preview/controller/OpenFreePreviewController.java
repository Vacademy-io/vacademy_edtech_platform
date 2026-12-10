package vacademy.io.admin_core_service.features.free_preview.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.config.cache.CacheScope;
import vacademy.io.admin_core_service.config.cache.ClientCacheable;
import vacademy.io.admin_core_service.features.audience.service.PublicLeadRateLimiter;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.CourseLessons;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LeadRequest;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LessonContent;
import vacademy.io.admin_core_service.features.free_preview.service.FreePreviewService;

import java.util.List;

/** Free lessons for visitors (no login). Only lessons the institute marked free are served. */
@RestController
@RequestMapping("/admin-core-service/open/v1/free-preview")
public class OpenFreePreviewController {

    private final FreePreviewService service;
    private final PublicLeadRateLimiter rateLimiter;

    public OpenFreePreviewController(FreePreviewService service, PublicLeadRateLimiter rateLimiter) {
        this.service = service;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/course")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PUBLIC)
    public ResponseEntity<CourseLessons> course(@RequestParam String courseId) {
        return ResponseEntity.ok(service.courseLessons(courseId));
    }

    @GetMapping("/institute")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PUBLIC)
    public ResponseEntity<List<CourseLessons>> institute(@RequestParam String instituteId) {
        return ResponseEntity.ok(service.instituteLessons(instituteId));
    }

    @GetMapping("/lesson")
    @ClientCacheable(maxAgeSeconds = 60, scope = CacheScope.PUBLIC)
    public ResponseEntity<LessonContent> lesson(@RequestParam String courseId, @RequestParam String slideId) {
        return service.lesson(courseId, slideId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/lead")
    public ResponseEntity<?> lead(@RequestBody LeadRequest body, HttpServletRequest request) {
        // Anonymous endpoint: cap abuse before any user or lead row is created.
        if (!rateLimiter.tryAcquire(clientIp(request), body == null ? null : body.getInstituteId())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body("Too many submissions. Please try again in a few minutes.");
        }
        return ResponseEntity.ok(service.captureLead(body));
    }

    /** Real client IP behind the ingress/CDN: X-Forwarded-For is a chain, take the first. */
    private static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        String real = request.getHeader("X-Real-IP");
        return real != null && !real.isBlank() ? real.trim() : request.getRemoteAddr();
    }
}
