package vacademy.io.admin_core_service.features.engagement.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * L7: a lead moved to another list leaves the engines that no longer target it and joins the
 * engines of its new list, within minutes instead of at the 02:30 UTC reconcile. Leaving cancels
 * what is still pending for it (an AI-call promise stays: the person asked for it on the call).
 *
 * <p>A member stays when the engine still reaches the person some other way: the new list is in
 * its audience too, or it also targets learners and the lead has an account (the reconcile's own
 * rule, PolicyGate.stopsAsLead).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementLeadMoveService {

    private final EngagementWakeDao dao;
    private final EngagementMemberRepository memberRepository;
    private final EngagementEngineRepository engineRepository;
    private final EngagementActionRepository actionRepository;
    private final EngagementEngineService engineService;

    /** To cancel the engines' queued calls on a hand-over; optional. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.telephony.queue.repository.AiCallQueueItemRepository aiCallQueueRepository;

    /**
     * @param enroll false for a bulk move: the exits still happen (they cost nothing and stop
     *               messages to the wrong list), the joins wait for the nightly reconcile so a
     *               500-lead move does not make 500 first looks at once
     * @return how many members left plus how many engines it joined
     */
    public int leadMoved(String instituteId, String leadRowId, String newAudienceId, String userId,
                         boolean enroll, Instant now) {
        if (instituteId == null || leadRowId == null || newAudienceId == null) return 0;
        List<EngagementMember> members = memberRepository.findAllById(dao.liveMemberIdsOfLeadRow(instituteId, leadRowId));
        Map<String, EngagementEngine> engines = engineRepository
                .findAllById(members.stream().map(EngagementMember::getEngineId).distinct().toList()).stream()
                .collect(Collectors.toMap(EngagementEngine::getId, Function.identity()));
        List<String> leaving = new ArrayList<>();
        for (EngagementMember m : members) {
            EngagementEngine engine = engines.get(m.getEngineId());
            if (engine == null || engine.isSystemManaged()) continue;
            if (engineService.targetsAudience(engine, newAudienceId)) continue;
            if (!PolicyGate.stopsAsLead(engine, m.getUserId())) continue;
            leaving.add(m.getId());
        }
        int changed = 0;
        if (!leaving.isEmpty()) {
            changed += memberRepository.exitMembers(leaving, now);
            actionRepository.cancelOpenForMembers(leaving,
                    "Cancelled: this lead was moved to another list.", now, true);
        }
        if (enroll) {
            changed += engineService.enrollNewLead(instituteId, newAudienceId, leadRowId, userId);
        }
        if (changed > 0) {
            log.info("Lead {} moved to list {}: {} engine membership(s) left, joins {}",
                    leadRowId, newAudienceId, leaving.size(), enroll ? "now" : "at the nightly reconcile");
        }
        return changed;
    }

    /**
     * D10 / O4: the lead showed interest and goes to a counsellor, so the AI stops now. Unlike a move,
     * every engine lets go of the person, including one that also targets the new list or targets
     * learners, everything still pending is cancelled (AI-call promises too: the counsellor answers
     * them) and the calls the engines queued are cancelled. Joins nothing.
     *
     * <p>Runs before the counsellor is assigned (X5): workflow messages on the assignment are held
     * back while the lead is still an active member, and must go out.
     *
     * @return how many memberships ended
     */
    public int handedOver(String instituteId, String leadRowId, String userId, Instant now) {
        if (instituteId == null || leadRowId == null) return 0;
        List<String> leaving = dao.liveMemberIdsOfPerson(instituteId, leadRowId, userId);
        int left = 0;
        if (!leaving.isEmpty()) {
            left = memberRepository.exitMembers(leaving, now);
            actionRepository.cancelOpenForMembers(leaving,
                    "Cancelled: the lead showed interest and was handed to a counsellor.", now, false);
        }
        if (aiCallQueueRepository != null) {
            // After the hand-over commits, in its own transaction: a failure here must not roll the
            // hand-over back, and the dial-time check (EngagementCallGuard) stops the call anyway.
            Runnable cancelCalls = () -> {
                try {
                    aiCallQueueRepository.cancelEngineCallsForLead(instituteId, leadRowId, userId,
                            "Cancelled: the lead was handed to a counsellor as interested.");
                } catch (RuntimeException e) {
                    log.warn("Hand-over of lead {}: queued engine calls not cancelled (the dial-time check still "
                            + "stops them): {}", leadRowId, e.getMessage());
                }
            };
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                cancelCalls.run();
                            }
                        });
            } else {
                cancelCalls.run();
            }
        }
        log.info("Lead {} handed to a counsellor: {} engine membership(s) ended", leadRowId, left);
        return left;
    }
}
