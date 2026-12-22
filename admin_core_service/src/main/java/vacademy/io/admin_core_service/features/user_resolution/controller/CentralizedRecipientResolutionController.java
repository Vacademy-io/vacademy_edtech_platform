package vacademy.io.admin_core_service.features.user_resolution.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.OwnServiceCallGuard;
import vacademy.io.admin_core_service.features.user_resolution.dto.CentralizedRecipientResolutionRequest;
import vacademy.io.admin_core_service.features.user_resolution.dto.PaginatedUserIdResponse;
import vacademy.io.admin_core_service.features.user_resolution.service.CentralizedRecipientResolutionService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/admin-core-service/v1/recipient-resolution")
@RequiredArgsConstructor
@Slf4j
public class CentralizedRecipientResolutionController {

    private final OwnServiceCallGuard ownServiceCallGuard;
    private final CentralizedRecipientResolutionService centralizedRecipientResolutionService;

    /**
     * Centralized API for resolving multiple recipient types with inclusions, exclusions, and custom field filters
     * Handles pagination internally and returns deduplicated user IDs
     */
    @PostMapping("/centralized")
    public ResponseEntity<PaginatedUserIdResponse> resolveRecipientsCentralized(
            @Valid @RequestBody CentralizedRecipientResolutionRequest request, HttpServletRequest http) {
        ownServiceCallGuard.require("recipient-resolution/centralized", http);

        log.info("Received centralized recipient resolution request for institute: {} with {} recipients",
                request.getInstituteId(), request.getRecipients().size());

        try {
            PaginatedUserIdResponse response = centralizedRecipientResolutionService.resolveRecipients(request);
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            // Fail loudly: an empty 200 reads as "nobody matched" and the campaign would be
            // marked sent to zero people. The caller decides whether it may retry or fall back.
            log.error("Error in centralized recipient resolution for institute: {}", request.getInstituteId(), e);
            return ResponseEntity.internalServerError().build();
        }
    }
}
