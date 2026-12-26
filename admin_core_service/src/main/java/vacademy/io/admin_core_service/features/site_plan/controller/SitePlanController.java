package vacademy.io.admin_core_service.features.site_plan.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanCreateRequest;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanResponse;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanUnitsUpdateRequest;
import vacademy.io.admin_core_service.features.site_plan.service.SitePlanService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** Dashboard side of plot layouts. Every call checks the caller is staff of instituteId. */
@RestController
@RequestMapping("/admin-core-service/v1/site-plan")
@RequiredArgsConstructor
public class SitePlanController {

    private final SitePlanService service;

    @GetMapping
    public ResponseEntity<List<SitePlanResponse>> list(@RequestAttribute("user") CustomUserDetails user,
                                                       @RequestParam String instituteId) {
        return ResponseEntity.ok(service.list(user, instituteId));
    }

    @GetMapping("/{planId}")
    public ResponseEntity<SitePlanResponse> get(@RequestAttribute("user") CustomUserDetails user,
                                                @RequestParam String instituteId, @PathVariable String planId) {
        return ResponseEntity.ok(service.get(user, instituteId, planId));
    }

    @PostMapping
    public ResponseEntity<SitePlanResponse> create(@RequestAttribute("user") CustomUserDetails user,
                                                   @RequestParam String instituteId,
                                                   @RequestBody SitePlanCreateRequest request) {
        return ResponseEntity.ok(service.create(user, instituteId, request));
    }

    @PutMapping("/{planId}/units")
    public ResponseEntity<SitePlanResponse> updateUnits(@RequestAttribute("user") CustomUserDetails user,
                                                        @RequestParam String instituteId, @PathVariable String planId,
                                                        @RequestBody SitePlanUnitsUpdateRequest request) {
        return ResponseEntity.ok(service.updateUnits(user, instituteId, planId, request));
    }
}
