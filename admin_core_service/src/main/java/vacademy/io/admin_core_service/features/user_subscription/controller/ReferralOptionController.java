package vacademy.io.admin_core_service.features.user_subscription.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.user_subscription.dto.ReferralOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionInstituteGuard;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/** Each route is for staff of the institute the option belongs to; {@link ReferralOptionInstituteGuard} decides. */
@RestController
@RequestMapping("/admin-core-service/v1/referral-option")
public class ReferralOptionController {

    private final ReferralOptionService referralOptionService;
    private final ReferralOptionInstituteGuard instituteGuard;

    public ReferralOptionController(ReferralOptionService referralOptionService,
            ReferralOptionInstituteGuard instituteGuard) {
        this.referralOptionService = referralOptionService;
        this.instituteGuard = instituteGuard;
    }

    @PostMapping
    public ResponseEntity<String> addReferralOption(@RequestBody ReferralOptionDTO referralOption,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        instituteGuard.checkAdd(user, referralOption);
        referralOption.setId(null); // always a new row, never one that is already there
        return ResponseEntity.ok(referralOptionService.addReferralOption(referralOption));
    }

    @DeleteMapping
    public ResponseEntity<String> deleteReferralOptions(@RequestBody List<String> referralOptionIds,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        return ResponseEntity.ok(referralOptionService.deleteReferralOptions(referralOptionIds,
                stored -> instituteGuard.checkDelete(user, stored)));
    }

    @GetMapping
    public ResponseEntity<List<ReferralOptionDTO>> getAllReferralOptions(@RequestParam String source,
            @RequestParam String sourceId,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        instituteGuard.checkList(user, sourceId);
        return ResponseEntity.ok(referralOptionService.getReferralOptions(source, sourceId));
    }

    @PutMapping("/{referralOptionId}")
    public ResponseEntity<String> updateReferralOption(@PathVariable String referralOptionId,
            @RequestBody ReferralOptionDTO referralOption,
            @RequestAttribute(value = "user", required = false) CustomUserDetails user) {
        return ResponseEntity.ok(referralOptionService.updateReferralOption(referralOptionId, referralOption,
                stored -> instituteGuard.checkUpdate(user, stored, referralOption)));
    }
}
