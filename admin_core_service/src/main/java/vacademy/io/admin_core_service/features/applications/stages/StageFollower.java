package vacademy.io.admin_core_service.features.applications.stages;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusGroups;
import vacademy.io.admin_core_service.features.audience.service.LeadStatusService;

import java.util.Objects;

/**
 * Moves leads along with their application, every two minutes. Only ever forward, and never a lead that is Converted or
 * Lost: what a counsellor decided stands.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StageFollower {

    static final String SOURCE = "ADMISSION";
    private static final int AT_ONCE = 500;

    private final DueStages due;
    private final AudienceResponseRepository leads;
    private final LeadStatusRepository stages;
    private final UserLeadProfileRepository profiles;
    private final LeadStatusService leadStatuses;
    private final PlatformTransactionManager transactionManager;

    @Scheduled(cron = "${admission.stages.cron:45 */2 * * * *}")
    @SchedulerLock(name = "AdmissionStageJob", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void run() {
        for (DueStages.Due next : due.find(AT_ONCE)) {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(t -> follow(next));
            } catch (Exception e) {
                log.warn("admission_stages.not_moved runId={} moment={}", next.runId(), next.moment(), e);
            }
        }
    }

    void follow(DueStages.Due next) {
        String leadId = due.leadOf(next.runId());
        AudienceResponse lead = leadId == null ? null : leads.findById(leadId).orElse(null);
        LeadStatus to = stages.findById(next.leadStatusId()).filter(s -> !Boolean.FALSE.equals(s.getIsActive())).orElse(null);
        boolean moves = lead != null && to != null && moves(lead, to, next);
        if (!due.claim(next, lead == null ? "NO_LEAD" : moves ? "MOVED" : "LEFT") || !moves) return;
        leadStatuses.changeLeadStatus(leadId, to.getId(), null, SOURCE);
    }

    private boolean moves(AudienceResponse lead, LeadStatus to, DueStages.Due next) {
        LeadStatus now = lead.getLeadStatusId() == null ? null : stages.findById(lead.getLeadStatusId()).orElse(null);
        String stage = now != null ? LeadStatusGroups.groupOf(now) : profileStage(lead, next.instituteId());
        if (LeadStatusGroups.TERMINAL_GROUPS.contains(Objects.toString(stage, ""))) return false;
        if (now == null || next.kind() == StageMoment.CLOSED || LeadStatusGroups.TERMINAL_GROUPS.contains(LeadStatusGroups.groupOf(to))) return true;
        // Within one stage only from the bare stage to a reason under it.
        if (Objects.equals(stage, LeadStatusGroups.groupOf(to))) return now.getParentId() == null && to.getParentId() != null;
        return order(to) > order(now);
    }

    private String profileStage(AudienceResponse lead, String instituteId) {
        String userId = lead.getUserId() != null ? lead.getUserId() : lead.getStudentUserId();
        return !StringUtils.hasText(userId) ? null
                : profiles.findByUserIdAndInstituteId(userId, instituteId).map(UserLeadProfile::getConversionStatus).orElse(null);
    }

    /** Where the stage stands in the institute's own list. */
    private int order(LeadStatus status) {
        LeadStatus stage = status.getParentId() == null ? status : stages.findById(status.getParentId()).orElse(status);
        return stage.getDisplayOrder() == null ? 0 : stage.getDisplayOrder();
    }
}
