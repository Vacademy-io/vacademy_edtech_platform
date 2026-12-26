package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.dto.BulkLeadStatusRequestDTO;
import vacademy.io.admin_core_service.features.audience.dto.BulkLeadStatusResponseDTO;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "Change status" in the leads list's Bulk actions menu.
 *
 * <p>Deliberately a thin loop over {@link LeadStatusService#changeLeadStatus} rather than a bulk
 * UPDATE: that method is the single path every status change goes through, and it also writes
 * {@code lead_status_history}, logs the timeline entry, emits {@code LEAD_STATUS_CHANGED} and
 * mirrors {@code user_lead_profile.conversion_status}. A bulk UPDATE would move the column and
 * silently skip all four, leaving the list and the side-view disagreeing (the dual-store
 * invariant) and any status-driven workflow unfired.</p>
 *
 * <p>It lives in its own bean, not on {@code LeadStatusService}, so each per-lead call goes
 * through the Spring proxy and gets its OWN transaction. Looping inside {@code LeadStatusService}
 * would be a self-invocation: the proxy is bypassed, {@code @Transactional} never applies, and
 * one bad lead would take the whole batch down with it.</p>
 *
 * <p>Partial success is the normal outcome and is reported per bucket — a selection carried over
 * from a stale page can name leads that were since deleted.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BulkLeadStatusService {

    /** How many failure reasons to hand back; enough for a useful toast, not a wall of text. */
    private static final int MAX_REPORTED_ERRORS = 5;

    private final LeadStatusService leadStatusService;
    private final AudienceResponseRepository audienceResponseRepository;
    private final LeadStatusRepository leadStatusRepository;
    private final AdmissionCourseRuleService admissionCourseRuleService;

    /** Off in tests that build this service by hand. */
    @Autowired(required = false)
    private LeadRecordGuard leadRecordGuard = LeadRecordGuard.off();

    public BulkLeadStatusResponseDTO changeStatusBulk(BulkLeadStatusRequestDTO request,
                                                      CustomUserDetails actor) {
        if (request == null || request.getStatusId() == null || request.getStatusId().isBlank()) {
            throw new VacademyException("statusId is required");
        }
        // De-duplicate up front: "select all across pages" can hand back the same response id
        // twice when a page boundary shifted between fetches, and a repeat would otherwise be
        // counted as a second (no-op) update.
        List<String> responseIds = request.getResponseIds() == null ? List.of()
                : new ArrayList<>(new LinkedHashSet<>(request.getResponseIds().stream()
                        .filter(id -> id != null && !id.isBlank())
                        .collect(Collectors.toList())));
        if (responseIds.isEmpty()) {
            return BulkLeadStatusResponseDTO.builder().errors(List.of()).build();
        }

        // Validate the target once rather than per lead — changeLeadStatus would re-read and
        // re-throw it for every id otherwise, turning one bad status id into N identical errors.
        if (!leadStatusRepository.existsById(request.getStatusId())) {
            throw new VacademyException("Lead status not found: " + request.getStatusId());
        }

        String source = request.getSource() != null && !request.getSource().isBlank()
                ? request.getSource() : "BULK_MANUAL";
        String actorUserId = actor != null ? actor.getUserId() : null;

        // One batch read so leads already on the target status are counted without a query each.
        Map<String, AudienceResponse> byId = audienceResponseRepository.findAllById(responseIds)
                .stream()
                .collect(Collectors.toMap(AudienceResponse::getId, Function.identity(), (a, b) -> a));

        // A lead of an institute the caller does not work in counts as one that does not exist.
        byId.keySet().removeAll(leadRecordGuard.leadsLeftOut("status_bulk", actor, byId.keySet()));

        // A move to CONVERTED under the institute's BLOCK rule leaves alone the leads whose
        // person has no course or fee plan here yet; the rest go through.
        Set<String> refused = admissionCourseRuleService.refusedForStaff(request.getStatusId(),
                byId.values().stream()
                        .filter(l -> !Objects.equals(l.getLeadStatusId(), request.getStatusId()))
                        .map(AudienceResponse::getId)
                        .collect(Collectors.toList()));

        // A stage that demands a sub-status refuses a human bulk move onto the bare stage. Checked
        // once here so every lead lands in the failed bucket with one clear reason, instead of N
        // identical errors (and BULK_MANUAL is not a source changeLeadStatus treats as manual).
        String needsSubStatus = requireChildRefusal(request.getStatusId(), source);

        int updated = 0;
        int unchanged = 0;
        int failed = 0;
        int blocked = 0;
        int needSubStatus = 0;
        List<String> errors = new ArrayList<>();

        for (String responseId : responseIds) {
            AudienceResponse lead = byId.get(responseId);
            if (lead == null) {
                failed++;
                addError(errors, "Lead " + responseId + " no longer exists");
                continue;
            }
            if (Objects.equals(lead.getLeadStatusId(), request.getStatusId())) {
                unchanged++;
                continue;
            }
            // Read again just before the change: an earlier lead of this batch can have moved this
            // one already (a conversion closes the person's other enquiries). It is then unchanged,
            // and no second history row is written for it.
            if (alreadyOn(responseId, request.getStatusId())) {
                unchanged++;
                continue;
            }
            if (needsSubStatus != null) {
                failed++;
                if (++needSubStatus == 1) addError(errors, needsSubStatus);
                continue;
            }
            if (refused.contains(responseId)) {
                failed++;
                blocked++;
                if (blocked == 1) {
                    addError(errors, admissionCourseRuleService.refusalMessageFor(request.getStatusId()));
                }
                continue;
            }
            try {
                leadStatusService.changeLeadStatus(responseId, request.getStatusId(), actorUserId, source);
                updated++;
            } catch (Exception ex) {
                failed++;
                addError(errors, "Lead " + responseId + ": " + ex.getMessage());
                log.warn("[BulkLeadStatus] Failed to restatus lead {}: {}", responseId, ex.getMessage());
            }
        }

        log.info("[BulkLeadStatus] institute={} actor={} target={} updated={} unchanged={} failed={} "
                        + "needCourse={} needSubStatus={}",
                request.getInstituteId(), actorUserId, request.getStatusId(), updated, unchanged, failed,
                blocked, needSubStatus);

        return BulkLeadStatusResponseDTO.builder()
                .updated(updated)
                .unchanged(unchanged)
                .failed(failed)
                .blocked(blocked)
                .errors(errors)
                .build();
    }

    /**
     * The refusal for a human bulk move onto a stage that requires a sub-status (and has live
     * ones), else null. Automation sources may still land on the bare stage, as in
     * {@link LeadStatusService#changeLeadStatus}.
     */
    private String requireChildRefusal(String statusId, String source) {
        if (!isHumanSource(source)) return null;
        try {
            LeadStatus target = leadStatusRepository.findById(statusId).orElse(null);
            if (target == null || !Boolean.TRUE.equals(target.getRequireChild())) return null;
            if (leadStatusRepository.countByParentIdAndIsActiveTrue(target.getId()) == 0) return null;
            return "Pick a reason under " + target.getLabel() + ".";
        } catch (Exception e) {
            return null; // changeLeadStatus still applies its own checks per lead
        }
    }

    /** The leads list bulk action (BULK_MANUAL, the default) and the manual sources. */
    static boolean isHumanSource(String source) {
        return source == null || "BULK_MANUAL".equalsIgnoreCase(source)
                || "MANUAL".equalsIgnoreCase(source) || "MANUAL_DISPOSITION".equalsIgnoreCase(source);
    }

    private boolean alreadyOn(String responseId, String statusId) {
        try {
            return audienceResponseRepository.findCurrentLeadStatusId(responseId)
                    .map(statusId::equals).orElse(false);
        } catch (Exception e) {
            return false; // changeLeadStatus reads the lead itself and reports what is wrong
        }
    }

    private void addError(List<String> errors, String message) {
        if (errors.size() < MAX_REPORTED_ERRORS) {
            errors.add(message);
        }
    }
}
