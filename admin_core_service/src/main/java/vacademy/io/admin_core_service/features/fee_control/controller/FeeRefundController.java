package vacademy.io.admin_core_service.features.fee_control.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.admin_activity_logs.annotation.Auditable;
import vacademy.io.admin_core_service.features.fee_control.dto.BounceRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.FeeRefundDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PaymentStandingRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.PendingApprovalsDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundCompleteDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundDecisionDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundRequestDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundSummaryDTO;
import vacademy.io.admin_core_service.features.fee_control.dto.RefundablePaymentDTO;
import vacademy.io.admin_core_service.features.fee_control.service.FeeRefundService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.time.LocalDate;
import java.util.List;

/**
 * Refunds of recorded fee payments, returned payments, and the list of requests waiting for an
 * approver. Who may call each route is decided in {@link FeeRefundService}; the refund and
 * return routes answer only while the institute has refunds turned on.
 */
@RestController
@RequestMapping("/admin-core-service/v1/fee-control")
@RequiredArgsConstructor
public class FeeRefundController {

    private final FeeRefundService refundService;

    /** What a payment holds for a refund: the balance that can still go back and the bills it paid. */
    @GetMapping("/refunds/payment/{paymentLogId}")
    public ResponseEntity<RefundablePaymentDTO> describe(
            @PathVariable String paymentLogId,
            @RequestParam("instituteId") String instituteId,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.describe(user, instituteId, paymentLogId));
    }

    /**
     * Where many payments stand at once: refunded, pending, returned, and what the caller may do
     * with each. {@code ids} are payment ids or ids of the fee receipts issued for them.
     */
    @PostMapping("/refunds/payments/standing")
    public ResponseEntity<List<PaymentStandingDTO>> standing(
            @RequestBody PaymentStandingRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.standing(user, request == null ? null : request.getInstituteId(),
                request == null ? null : request.getIds()));
    }

    /** A learner's paid and returned payments in the institute with where each stands, newest first. */
    @GetMapping("/refunds/payments")
    public ResponseEntity<List<PaymentStandingDTO>> standingOfLearner(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("userId") String userId,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.standingOfLearner(user, instituteId, userId));
    }

    /** Refunds and returned payments, newest first. {@code status} and {@code kind} are optional. */
    @GetMapping("/refunds")
    public ResponseEntity<List<FeeRefundDTO>> list(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "kind", required = false) String kind,
            @RequestParam(value = "subOrgIds", required = false) List<String> subOrgIds,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.list(user, instituteId, status, kind, subOrgIds));
    }

    /** Money refunded in a date range, by the day it went back, per centre and mode. */
    @GetMapping("/refunds/summary")
    public ResponseEntity<RefundSummaryDTO> summary(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "subOrgIds", required = false) List<String> subOrgIds,
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.summary(user, instituteId, subOrgIds, from, to));
    }

    @PostMapping("/refunds")
    @Auditable(
            entityType = "PAYMENT",
            action = "CREATE",
            entityIdExpr = "#result?.body?.id",
            descriptionExpr = "'requested a refund of ' + #request?.amount + ' on payment ' + #request?.paymentLogId")
    public ResponseEntity<FeeRefundDTO> request(
            @RequestBody RefundRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.request(user, request));
    }

    @PostMapping("/refunds/{refundId}/approve")
    @Auditable(
            entityType = "PAYMENT",
            action = "STATUS_CHANGE",
            entityIdExpr = "#refundId",
            descriptionExpr = "'approved a refund request'")
    public ResponseEntity<FeeRefundDTO> approve(
            @PathVariable String refundId,
            @RequestBody(required = false) RefundDecisionDTO decision,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.decide(user, refundId, true, decision == null ? null : decision.getNote()));
    }

    @PostMapping("/refunds/{refundId}/reject")
    @Auditable(
            entityType = "PAYMENT",
            action = "STATUS_CHANGE",
            entityIdExpr = "#refundId",
            descriptionExpr = "'rejected a refund request'")
    public ResponseEntity<FeeRefundDTO> reject(
            @PathVariable String refundId,
            @RequestBody(required = false) RefundDecisionDTO decision,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.decide(user, refundId, false, decision == null ? null : decision.getNote()));
    }

    /** The requester (or an institute admin) takes back a request that is still waiting. */
    @PostMapping("/refunds/{refundId}/withdraw")
    @Auditable(
            entityType = "PAYMENT",
            action = "STATUS_CHANGE",
            entityIdExpr = "#refundId",
            descriptionExpr = "'withdrew a refund request'")
    public ResponseEntity<FeeRefundDTO> withdraw(
            @PathVariable String refundId,
            @RequestBody(required = false) RefundDecisionDTO decision,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.withdraw(user, refundId, decision == null ? null : decision.getNote()));
    }

    @PostMapping("/refunds/{refundId}/complete")
    @Auditable(
            entityType = "PAYMENT",
            action = "STATUS_CHANGE",
            entityIdExpr = "#refundId",
            descriptionExpr = "'completed a refund'"
                    + " + (#how?.refundMode != null ? ' paid by ' + #how.refundMode : '')")
    public ResponseEntity<FeeRefundDTO> complete(
            @PathVariable String refundId,
            @RequestBody RefundCompleteDTO how,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.complete(user, refundId, how));
    }

    /** Records that a hand-recorded payment was returned unpaid. No approval. */
    @PostMapping("/bounces")
    @Auditable(
            entityType = "PAYMENT",
            action = "STATUS_CHANGE",
            entityIdExpr = "#request?.paymentLogId",
            descriptionExpr = "'marked payment ' + #request?.paymentLogId + ' as returned unpaid'")
    public ResponseEntity<FeeRefundDTO> bounce(
            @RequestBody BounceRequestDTO request,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.bounce(user, request));
    }

    /** Concession requests and refund requests waiting for the caller's decision. */
    @GetMapping("/approvals/pending")
    public ResponseEntity<PendingApprovalsDTO> pending(
            @RequestParam("instituteId") String instituteId,
            @RequestParam(value = "subOrgIds", required = false) List<String> subOrgIds,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(refundService.pending(user, instituteId, subOrgIds));
    }
}
