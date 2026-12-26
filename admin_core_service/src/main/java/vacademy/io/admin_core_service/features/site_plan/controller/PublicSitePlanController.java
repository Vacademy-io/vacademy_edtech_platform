package vacademy.io.admin_core_service.features.site_plan.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.config.cache.CacheScope;
import vacademy.io.admin_core_service.config.cache.ClientCacheable;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanResponse;
import vacademy.io.admin_core_service.features.site_plan.service.SitePlanService;

/** What the sitePlan section of a public site reads: the drawing and each plot's status, no staff notes. */
@RestController
@RequestMapping("/admin-core-service/public/site-plan/v1")
@RequiredArgsConstructor
public class PublicSitePlanController {

    private final SitePlanService service;

    /** Cached for 30 seconds only: a plot marked booked must not stay on offer. */
    @GetMapping("/{planId}")
    @ClientCacheable(maxAgeSeconds = 30, scope = CacheScope.PUBLIC)
    public ResponseEntity<SitePlanResponse> get(@PathVariable String planId) {
        return service.publicGet(planId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }
}
