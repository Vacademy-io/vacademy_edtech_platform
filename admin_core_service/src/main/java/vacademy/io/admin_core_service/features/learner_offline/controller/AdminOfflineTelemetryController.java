package vacademy.io.admin_core_service.features.learner_offline.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.learner_offline.dto.OfflineDiscrepancyReviewRequest;
import vacademy.io.admin_core_service.features.learner_offline.dto.OfflineDownloadTelemetryDTO;
import vacademy.io.admin_core_service.features.learner_offline.dto.OfflineLearnerDownloadDTO;
import vacademy.io.admin_core_service.features.learner_offline.dto.OfflineSyncDiscrepancyDTO;
import vacademy.io.admin_core_service.features.learner_offline.entity.OfflineSyncDiscrepancy;
import vacademy.io.admin_core_service.features.learner_offline.repository.OfflineSyncDiscrepancyRepository;
import vacademy.io.admin_core_service.features.learner_offline.service.OfflineDownloadStateService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

/** Admin discrepancy review + download telemetry (offline plan, Parts A4/A5). */
@RestController
@RequestMapping("/admin-core-service/admin/offline/v1")
@RequiredArgsConstructor
public class AdminOfflineTelemetryController {

    private final OfflineSyncDiscrepancyRepository offlineSyncDiscrepancyRepository;
    private final OfflineDownloadStateService offlineDownloadStateService;

    /** The list of one batch. */
    @GetMapping("/discrepancies")
    public ResponseEntity<Page<OfflineSyncDiscrepancyDTO>> listDiscrepancies(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam(value = "packageSessionId", required = false) String packageSessionId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        if (!StringUtils.hasText(packageSessionId)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Please choose a batch");
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by("createdAt").descending());
        Page<OfflineSyncDiscrepancy> result = status != null
                ? offlineSyncDiscrepancyRepository.findByPackageSessionIdAndStatus(packageSessionId, status, pageable)
                : offlineSyncDiscrepancyRepository.findByPackageSessionId(packageSessionId, pageable);
        return ResponseEntity.ok(result.map(OfflineSyncDiscrepancyDTO::from));
    }

    @PutMapping("/discrepancies/{id}/review")
    public ResponseEntity<String> reviewDiscrepancy(@RequestAttribute("user") CustomUserDetails user,
            @PathVariable("id") String id, @RequestBody OfflineDiscrepancyReviewRequest request) {
        OfflineSyncDiscrepancy row = offlineSyncDiscrepancyRepository.findById(id)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Discrepancy not found"));
        row.setStatus(request != null && request.getStatus() != null ? request.getStatus() : "REVIEWED");
        offlineSyncDiscrepancyRepository.save(row);
        return ResponseEntity.ok("Discrepancy updated");
    }

    /** Admin Downloads tab: who downloaded this batch, on which device. */
    @GetMapping("/telemetry/learners")
    public ResponseEntity<List<OfflineLearnerDownloadDTO>> learnerDownloads(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam("packageSessionId") String packageSessionId) {
        return ResponseEntity.ok(offlineDownloadStateService.getLearnerDownloads(packageSessionId));
    }

    @GetMapping("/telemetry/downloads")
    public ResponseEntity<OfflineDownloadTelemetryDTO> downloadTelemetry(
            @RequestAttribute("user") CustomUserDetails user,
            @RequestParam("packageSessionId") String packageSessionId) {
        return ResponseEntity.ok(offlineDownloadStateService.getTelemetry(packageSessionId));
    }
}
