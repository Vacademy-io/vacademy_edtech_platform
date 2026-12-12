package vacademy.io.admin_core_service.features.fee_management.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.fee_management.dto.OptionalFeeDTO;
import vacademy.io.admin_core_service.features.fee_management.service.FeeAccessGuard;
import vacademy.io.admin_core_service.features.fee_management.service.OptionalFeeService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/** Optional parts of an enrolled student's fee plan: which they take, starting one, stopping one. */
@RestController
@RequestMapping("/admin-core-service/v1/fee-management/user-plan/{userPlanId}/optional-fees")
@RequiredArgsConstructor
public class OptionalFeeController {

    private final OptionalFeeService optionalFees;
    private final FeeAccessGuard feeAccessGuard;

    @GetMapping
    public ResponseEntity<List<OptionalFeeDTO>> list(@PathVariable String userPlanId,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(optionalFees.list(staffOf(userPlanId, user)));
    }

    @PostMapping("/{feeTypeId}/add")
    @Auditable(entityType = "FEE_PLAN", action = "UPDATE", entityIdExpr = "#userPlanId",
            descriptionExpr = "'added optional fee ' + #feeTypeId + ' to the plan'")
    public ResponseEntity<Map<String, Integer>> add(@PathVariable String userPlanId, @PathVariable String feeTypeId,
                                                    @RequestBody(required = false) OptionalFeeDTO.Change change,
                                                    @RequestAttribute("user") CustomUserDetails user) {
        OptionalFeeService.Subject subject = staffOf(userPlanId, user);
        return ResponseEntity.ok(Map.of("bills", optionalFees.add(subject, feeTypeId, change == null ? null : change.fromDate())));
    }

    @PostMapping("/{feeTypeId}/stop")
    @Auditable(entityType = "FEE_PLAN", action = "CANCEL", entityIdExpr = "#userPlanId",
            descriptionExpr = "'stopped optional fee ' + #feeTypeId + ': ' + #change?.reason")
    public ResponseEntity<Map<String, Integer>> stop(@PathVariable String userPlanId, @PathVariable String feeTypeId,
                                                     @RequestBody(required = false) OptionalFeeDTO.Change change,
                                                     @RequestAttribute("user") CustomUserDetails user) {
        OptionalFeeService.Subject subject = staffOf(userPlanId, user);
        return ResponseEntity.ok(Map.of("stopped", optionalFees.stop(subject, feeTypeId,
                change == null ? null : change.fromDate(), change == null ? null : change.reason(), user.getUserId())));
    }

    private OptionalFeeService.Subject staffOf(String userPlanId, CustomUserDetails user) {
        OptionalFeeService.Subject subject = optionalFees.subject(userPlanId);
        feeAccessGuard.requireStaff(user, subject.plan().getInstituteId());
        return subject;
    }
}
