package vacademy.io.admin_core_service.features.billing_profile.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileDTO;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.billing_profile.service.BillingProfileResolver;
import vacademy.io.admin_core_service.features.billing_profile.service.BillingProfileService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Billing profiles of an institute. Every route is for an institute admin: the caller must
 * hold the ADMIN authority for the institute named by the {@code clientId} header, and that
 * institute must be the one in the request. The root-user flag is not consulted.
 */
@RestController
@RequestMapping("/admin-core-service/v1/billing-profiles")
@RequiredArgsConstructor
public class BillingProfileController {

    private final BillingProfileService billingProfileService;
    private final BillingProfileResolver billingProfileResolver;
    private final InstituteAccessValidator instituteAccessValidator;

    @GetMapping
    public ResponseEntity<List<BillingProfileDTO>> list(
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(billingProfileService.list(instituteId));
    }

    /** Which profile applies to a record of this centre (no centre = head office); empty body when none. */
    @GetMapping("/resolve")
    public ResponseEntity<BillingProfileSnapshot> resolve(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "subOrgId", required = false) String subOrgId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(billingProfileResolver.resolve(instituteId, subOrgId));
    }

    @GetMapping("/{profileId}")
    public ResponseEntity<BillingProfileDTO> get(
            @PathVariable String profileId,
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(billingProfileService.get(instituteId, profileId));
    }

    @PostMapping
    public ResponseEntity<BillingProfileDTO> create(
            @RequestParam("instituteId") String instituteId,
            @RequestBody BillingProfileDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(billingProfileService.create(instituteId, request, user.getUserId()));
    }

    @PutMapping("/{profileId}")
    public ResponseEntity<BillingProfileDTO> update(
            @PathVariable String profileId,
            @RequestParam("instituteId") String instituteId,
            @RequestBody BillingProfileDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(billingProfileService.update(instituteId, profileId, request, user.getUserId()));
    }

    @DeleteMapping("/{profileId}")
    public ResponseEntity<Void> delete(
            @PathVariable String profileId,
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        billingProfileService.delete(instituteId, profileId, user.getUserId());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{profileId}/centres/{subOrgId}")
    public ResponseEntity<BillingProfileDTO> assignCentre(
            @PathVariable String profileId,
            @PathVariable String subOrgId,
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        return ResponseEntity.ok(billingProfileService.assignCentre(instituteId, profileId, subOrgId, user.getUserId()));
    }

    @DeleteMapping("/centres/{subOrgId}")
    public ResponseEntity<Void> unassignCentre(
            @PathVariable String subOrgId,
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        instituteAccessValidator.requireInstituteAdmin(user, instituteId);
        billingProfileService.unassignCentre(instituteId, subOrgId, user.getUserId());
        return ResponseEntity.noContent().build();
    }
}
