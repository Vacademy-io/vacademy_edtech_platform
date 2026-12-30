package vacademy.io.admin_core_service.features.engagement.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.audience.dto.CreateLeadFollowupRequest;
import vacademy.io.admin_core_service.features.audience.service.LeadFollowupService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * E8: a reply nobody answered must not vanish when its inbox task runs out of time. It becomes a CRM
 * follow-up, due now, for the lead's counsellor (else the first person the engine alerts), and the team is
 * told once more. Only a reply that is not a lead row (a learner engine) simply expires, still with the alert.
 */
@Component
@Slf4j
public class EngagementUnansweredReplies {

    /** Replies that ran out of time longer ago are history: a deploy does not turn old ones into work. */
    static final Duration LOOK_BACK = Duration.ofDays(7);
    private static final int BATCH = 200;

    private final EngagementActionRepository actionRepository;
    private final EngagementEngineRepository engineRepository;
    private final EngagementMemberRepository memberRepository;
    private final EngagementCoordinationDao coordinationDao;

    @Autowired(required = false)
    private EngagementTeamAlertService teamAlertService;

    @Autowired(required = false)
    @Lazy
    private LeadFollowupService leadFollowupService;

    public EngagementUnansweredReplies(EngagementActionRepository actionRepository,
                                       EngagementEngineRepository engineRepository,
                                       EngagementMemberRepository memberRepository,
                                       EngagementCoordinationDao coordinationDao) {
        this.actionRepository = actionRepository;
        this.engineRepository = engineRepository;
        this.memberRepository = memberRepository;
        this.coordinationDao = coordinationDao;
    }

    /** @return how many replies were handed to a person as a follow-up */
    public int handOver(Instant now) {
        List<EngagementAction> due;
        try {
            due = actionRepository.findRepliesOutOfTime(now, now.minus(LOOK_BACK), BATCH);
        } catch (RuntimeException e) {
            log.warn("Out-of-time reply lookup failed: {}", e.getMessage());
            return 0;
        }
        int followups = 0;
        for (EngagementAction task : due) {
            try {
                if (handOne(task, now)) followups++;
            } catch (RuntimeException e) {
                log.warn("Out-of-time reply {} not handed over: {}", task.getId(), e.getMessage());
            }
        }
        if (!due.isEmpty()) log.info("Out-of-time replies: {} seen, {} became follow-ups", due.size(), followups);
        return followups;
    }

    private boolean handOne(EngagementAction task, Instant now) {
        EngagementEngine engine = engineRepository.findById(task.getEngineId()).orElse(null);
        EngagementMember member = task.getMemberId() != null ? memberRepository.findById(task.getMemberId()).orElse(null) : null;
        String responseId = member != null ? member.getAudienceResponseId() : null;
        String owner = null;
        if (engine != null && member != null) {
            owner = responseId != null ? coordinationDao.leadOwnerUserId(engine.getInstituteId(), responseId) : null;
            if (owner == null && teamAlertService != null) {
                List<String> told = teamAlertService.recipients(engine, member);
                owner = told.isEmpty() ? null : told.get(0);
            }
        }
        String theirWords = EngagementSweepJob.theirWords(task.getRationale());
        String followupId = null;
        if (engine != null && responseId != null && owner != null && leadFollowupService != null) {
            CreateLeadFollowupRequest req = new CreateLeadFollowupRequest();
            req.setAudienceResponseId(responseId);
            req.setInstituteId(engine.getInstituteId());
            req.setScheduleTime(java.sql.Timestamp.from(now));
            req.setContent(followupText(task.getChannel(), theirWords, task.getDraftBody()));
            String by = owner;
            followupId = EngagementWakeService.withoutWakes(() -> leadFollowupService.create(req, principal(by)).getId());
        }
        String reason = followupId != null ? "Not answered in time: now a CRM follow-up for a person"
                : "Not answered in time";
        if (actionRepository.expireReplyWithReason(task.getId(), reason, now) == 0) return false;
        if (engine != null && member != null && teamAlertService != null) {
            teamAlertService.notifyEscalated(engine, member, task,
                    "not answered in time" + (followupId != null ? ". It is now a CRM follow-up, due now, for the lead's "
                            + "counsellor" : ""), theirWords);
        }
        return followupId != null;
    }

    /** What the follow-up says: the reply, and the ready draft when there is one. */
    static String followupText(String channel, String theirWords, String draft) {
        String via = "WHATSAPP".equals(channel) ? "WhatsApp" : "EMAIL".equals(channel) ? "email" : "a message";
        return "They replied by " + via + " and nobody answered in time. Answer them or call them today."
                + (theirWords != null && !theirWords.isBlank() ? " Their message: " + theirWords : "")
                + (draft != null && !draft.isBlank() ? " Drafted answer: " + draft.trim() : "");
    }

    private static vacademy.io.common.auth.model.CustomUserDetails principal(String userId) {
        var dto = new vacademy.io.common.auth.dto.UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername("Engagement engine");
        return new vacademy.io.common.auth.model.CustomUserDetails(dto);
    }
}
