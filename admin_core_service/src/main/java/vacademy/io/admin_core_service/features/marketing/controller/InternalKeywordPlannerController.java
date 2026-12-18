package vacademy.io.admin_core_service.features.marketing.controller;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.marketing.service.KeywordPlannerService;

import java.util.List;
import java.util.Map;

/**
 * Keyword Planner for the blog topic researcher in ai_service. Guarded by InternalAuthFilter
 * (HMAC service headers) via the /admin-core-service/internal/** matcher, never a user JWT.
 * geo is a Google geo target id (2356 = India), language a language constant id (1000 = English).
 */
@RestController
@RequestMapping("/admin-core-service/internal/marketing/v1/keyword-planner")
@RequiredArgsConstructor
public class InternalKeywordPlannerController {

    private final KeywordPlannerService keywordPlannerService;

    @PostMapping("/historical-metrics")
    public ResponseEntity<Map<String, Object>> historicalMetrics(@RequestBody PlannerRequest req) {
        return ResponseEntity.ok(Map.of("results",
                keywordPlannerService.historicalMetrics(req.getKeywords(), req.getGeo(), req.getLanguage())));
    }

    @PostMapping("/ideas")
    public ResponseEntity<Map<String, Object>> ideas(@RequestBody PlannerRequest req) {
        int limit = req.getLimit() == null ? 200 : req.getLimit();
        return ResponseEntity.ok(Map.of("results",
                keywordPlannerService.ideas(req.getKeywords(), req.getGeo(), req.getLanguage(), limit)));
    }

    @Data
    public static class PlannerRequest {
        private List<String> keywords;
        private String geo;
        private String language;
        private Integer limit;
    }
}
