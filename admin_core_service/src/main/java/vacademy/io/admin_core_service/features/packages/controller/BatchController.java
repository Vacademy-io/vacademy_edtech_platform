package vacademy.io.admin_core_service.features.packages.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.packages.dto.PackageDTOWithBatchDetails;
import vacademy.io.admin_core_service.features.packages.dto.PackageSearchRequestDTO;
import vacademy.io.admin_core_service.features.packages.service.BatchService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

@RestController
@RequestMapping("/admin-core-service/batch/v1")
public class BatchController {

    private final BatchService batchService;

    /** Batch listings are for members of the institute; batch changes for its staff. */
    @org.springframework.beans.factory.annotation.Autowired
    private vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    @org.springframework.beans.factory.annotation.Autowired
    private vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScopeService teacherScopeService;

    public BatchController(BatchService batchService) {
        this.batchService = batchService;
    }

    @GetMapping("batches-by-session")
    public ResponseEntity<List<PackageDTOWithBatchDetails>> getBatchDetails(
            @RequestParam(required = false) String sessionId,
            @RequestParam String instituteId,
            @RequestAttribute("user") CustomUserDetails user) {

        staffRouteGuard.stagedMemberOfInstitute("batches.bySession", user, instituteId);
        List<PackageDTOWithBatchDetails> batchDetails = batchService.getBatchDetails(sessionId, instituteId, user);
        // "Teachers see only their assigned batches": only assigned batches, and only the courses
        // that still have one.
        vacademy.io.admin_core_service.features.teacher_scope.service.TeacherScope teacherScope =
                teacherScopeService.scopeFor(user, instituteId);
        if (teacherScope.restricted()) {
            List<PackageDTOWithBatchDetails> kept = new java.util.ArrayList<>();
            for (PackageDTOWithBatchDetails pkg : batchDetails) {
                List<vacademy.io.admin_core_service.features.packages.dto.BatchProjection> batches =
                        teacherScope.keepBatches(pkg.getBatches(),
                                vacademy.io.admin_core_service.features.packages.dto.BatchProjection::getPackageSessionId);
                if (!batches.isEmpty()) {
                    kept.add(new PackageDTOWithBatchDetails(pkg.getPackageDTO(), batches));
                }
            }
            batchDetails = kept;
        }
        return ResponseEntity.ok(batchDetails);
    }

    @DeleteMapping("/delete-batches")
    public ResponseEntity<String> deleteBatches(@RequestBody String[] packageSessionIds, @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSessions("batches.delete", userDetails,
                packageSessionIds == null ? null : java.util.Arrays.asList(packageSessionIds));
        return ResponseEntity.ok(batchService.deletePackageSession(packageSessionIds, userDetails));
    }

    /**
     * Toggle the "sub-org associated" flag on the given package sessions.
     * Backs the "is sub-org associated" toggle on the Course Details settings.
     */
    @PutMapping("/sub-org-associated")
    public ResponseEntity<Boolean> setSubOrgAssociated(
            @RequestBody List<String> packageSessionIds,
            @RequestParam("isOrgAssociated") boolean isOrgAssociated,
            @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSessions("batches.setSubOrgAssociated", userDetails, packageSessionIds);
        return ResponseEntity.ok(batchService.setOrgAssociated(packageSessionIds, isOrgAssociated));
    }

    @PostMapping("/search")
    public ResponseEntity<Page<PackageDTOWithBatchDetails>> searchPackages(
            @RequestBody PackageSearchRequestDTO searchRequest,
            Pageable pageable) {

        Page<PackageDTOWithBatchDetails> results = batchService.searchPackagesByInstitute(
                searchRequest.getInstituteId(),
                searchRequest.getStatus(),
                searchRequest.getLevelIds(),
                searchRequest.getTags(),
                searchRequest.getSearchByName(),
                pageable);
        return ResponseEntity.ok(results);
    }
}
