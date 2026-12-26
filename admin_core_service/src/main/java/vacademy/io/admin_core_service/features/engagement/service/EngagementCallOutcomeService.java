package vacademy.io.admin_core_service.features.engagement.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries.LiveMember;
import vacademy.io.admin_core_service.features.telephony.core.AiCallFollowThrough;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiCallResult;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiCallResultRepository;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What an engine does with the outcome of its AI call. A demo the person agreed to or clear interest
 * reaches the team straight away, by email, bell alert and a CRM follow-up, because the agent told them
 * someone would confirm. A refusal or a wrong number takes them out of that engine.
 *
 * <p>Only leads an engine works: first the engines that call with this agent, then, for interest (S2),
 * any engine that holds the lead, then the engine that last worked it. A bulk campaign of thousands
 * of calls to leads no engine ever worked keeps its own workflow and does not email the team per
 * call. Every step is best effort.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementCallOutcomeService {

    public enum Verdict { BOOKED, INTERESTED, TURNED_DOWN, NONE }

    /** Agent vocabularies vary, so these match a normalized label (as the voice bot's analyser does). */
    private static final Pattern TURNED_DOWN =
            Pattern.compile("notinterested|wrongnumber|notrelevant|donotcall|wrongperson");
    private static final Pattern NEGATED = Pattern.compile("not|cancel|declin|reject|noshow|lost");
    private static final Pattern BOOKED = Pattern.compile("book|schedul|appointment|demo|meeting");
    /**
     * S3: labels that mean interest without the word: Hot_Lead, Send_Brochure, Share_Details. Not fees or
     * pricing: agents also name objections that way (Fee_Too_High, Pricing_Objection).
     */
    private static final Pattern INTEREST_LABEL =
            Pattern.compile("hotlead|brochure|sendinfo|senddetails|shareinfo|sharedetails");
    /** An objection is never interest, whatever else the label says. */
    private static final Pattern OBJECTION = Pattern.compile("objection|toohigh|expensive|costly|complain");
    /** S3: the provider's own interest field (free text: High, Hot, Very interested). */
    private static final Pattern HIGH_INTEREST = Pattern.compile("high|hot|veryinterested|strong");
    private static final int MAX_ANSWERS = 10;
    private static final int MAX_ANSWER_CHARS = 200;
    private static final int MAX_GIST_CHARS = 250;

    private final EngagementReplyMemberQueries memberQueries;
    private final EngagementEngineRepository engineRepository;
    private final EngagementMemberRepository memberRepository;
    private final EngagementLeadOutcomeService outcomeService;
    private final EngagementTeamAlertService teamAlert;
    private final AiCallResultRepository resultRepository;

    /** Lazy: telephony reaches back into the engine. */
    @Autowired
    @Lazy
    private AiCallFollowThrough followThrough;

    /** A wrong number moves a Lead Agent lead to its next phone (P3); optional. */
    @Autowired(required = false)
    private EngagementContactRotation contactRotation;

    /** For the rotation's note on the engine history; optional. */
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository actionRepository;

    /** Interest on a call hands the lead to a counsellor (channels.interestedListId); optional. */
    @Autowired(required = false)
    @Lazy
    private EngagementInterestHandover interestHandover;

    public static Verdict verdict(String disposition) {
        String d = disposition == null ? "" : disposition.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        if (d.isEmpty()) return Verdict.NONE;
        if (TURNED_DOWN.matcher(d).find()) return Verdict.TURNED_DOWN;
        if (NEGATED.matcher(d).find() || OBJECTION.matcher(d).find()) return Verdict.NONE;
        if (BOOKED.matcher(d).find()) return Verdict.BOOKED;
        return d.contains("interested") || INTEREST_LABEL.matcher(d).find() ? Verdict.INTERESTED : Verdict.NONE;
    }

    /**
     * The call's verdict from its label, else from the interest the provider recorded (S3): a label the
     * agent's author named differently ("Call_Completed") with interest High is still a hot lead. A
     * refusal in the label always wins.
     */
    static Verdict verdictOf(AiCallResult r) {
        Verdict byLabel = verdict(r.getDisposition());
        if (byLabel != Verdict.NONE) return byLabel;
        String level = r.getInterestLevel() == null ? ""
                : r.getInterestLevel().replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
        String label = r.getDisposition() == null ? ""
                : r.getDisposition().replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        if (NEGATED.matcher(label).find() || OBJECTION.matcher(label).find()
                || level.startsWith("not") || level.startsWith("no")) return Verdict.NONE;
        return HIGH_INTEREST.matcher(level).find() ? Verdict.INTERESTED : Verdict.NONE;
    }

    public void onCallEnded(AiCallResult r, String responseId, String userId, String instituteId) {
        Verdict verdict = verdictOf(r);
        if (verdict == Verdict.NONE || instituteId == null) return;
        List<LiveMember> live = r.getCampaignId() == null ? List.of()
                : memberQueries.findLiveMembersOfLeadForAgent(instituteId,
                        responseId != null ? responseId : "", userId != null ? userId : "", r.getCampaignId());
        if (live.isEmpty() && verdict != Verdict.TURNED_DOWN) {
            // S2: interest is the lead's, not one engine's. A callback on the inbound line (its own agent),
            // a paused engine or a swapped agent still reaches the lead's other engines, and with no engine
            // at all the lead still goes to the interested-leads counsellor.
            live = memberQueries.findLiveMembersOfLead(instituteId,
                    responseId != null ? responseId : "", userId != null ? userId : "");
            if (live.isEmpty()) {
                handOverWithoutMember(r, responseId, instituteId, verdict == Verdict.BOOKED);
                return;
            }
        }
        if (live.isEmpty()) return;

        Instant now = Instant.now();
        if (verdict == Verdict.TURNED_DOWN) {
            // P3: a wrong number is the number's outcome, not the organisation's. A Lead Agent lead with
            // another phone on file moves to it and stays in its engines.
            if (isWrongNumber(r.getDisposition()) && contactRotation != null && responseId != null) {
                var next = contactRotation.rotateAfterWrongNumber(instituteId, responseId);
                if (next.isPresent()) {
                    noteRotation(instituteId, live.get(0), r.getDisposition());
                    try {
                        memberRepository.prioritise(live.stream().map(LiveMember::getMemberId).toList(), now);
                    } catch (Exception e) {
                        log.warn("Could not put rotated members first: {}", e.getMessage());
                    }
                    return;
                }
            }
            outcomeService.exitAfterCall(instituteId, live, r.getDisposition(), now);
            return;
        }
        // They are waiting for what the agent promised (a link, a confirmation): decide them first.
        try {
            memberRepository.prioritise(live.stream().map(LiveMember::getMemberId).toList(), now);
        } catch (Exception e) {
            log.warn("Could not put call outcome members first: {}", e.getMessage());
        }
        boolean booked = verdict == Verdict.BOOKED;
        // The analyser reads "already booked" as nothing left to do, but nobody has confirmed it yet.
        if (booked && "SKIP".equals(r.getFollowUp())) {
            resultRepository.updateFollowUp(r.getId(), "CALL", gistForBooked(r));
        }
        String task = booked ? "demo agreed on the call. Confirm it with them." : "interested on the call. Call them.";
        String who = r.getCustomerName() != null && !r.getCustomerName().isBlank()
                ? r.getCustomerName() : (r.getPhoneNumber() != null ? r.getPhoneNumber() : "A lead");

        LiveMember target = live.get(0);
        var engine = engineRepository.findById(target.getEngineId()).orElse(null);
        var member = memberRepository.findById(target.getMemberId()).orElse(null);
        // D3: interest on the call hands the lead to a counsellor first (the engine's interested-leads list
        // and its pool), so the follow-up below and the alert go to that counsellor. One alert per call:
        // the handover's own is off and this one says where the lead went.
        var handedOver = engine != null && interestHandover != null
                ? interestHandover.handOver(engine, target.getMemberId(), "AI_CALL",
                        booked ? "Agreed to a demo on the AI call" : "Showed interest on the AI call",
                        r.getAiSummary(), false)
                : null;
        String followupId = followThrough != null ? followThrough.createHotLeadFollowup(r, responseId, userId,
                instituteId, now, who + ": " + task + answersOf(r, " ")) : null;
        if (engine == null || member == null) return;
        teamAlert.notifyCallOutcome(engine, member, r.getId(),
                (booked ? "Demo agreed: " : "Interested: ") + who,
                (booked ? "agreed to a demo" : "showed interest") + " on the AI call of \"" + engine.getName() + "\"."
                        + (r.getAiSummary() != null ? "\n\nSummary: " + r.getAiSummary().trim() : "")
                        + answersOf(r, "\n")
                        + "\n\n" + (handedOver != null ? EngagementInterestHandover.describe(handedOver) + " " : "")
                        + (followupId != null ? "A follow-up is in the CRM, due now. " : "")
                        + (booked ? "The agent told them the team will confirm the demo, so please confirm it today."
                                  : "Please call them while they are interested."));
        log.info("Call outcome {} for member {}: team told, follow-up {}", r.getDisposition(), target.getMemberId(), followupId);
    }

    /** S2: no engine holds the lead now; it still goes to the counsellor of its engines' interested list. */
    private void handOverWithoutMember(AiCallResult r, String responseId, String instituteId, boolean booked) {
        if (interestHandover == null || responseId == null) return;
        try {
            var done = interestHandover.handOverLead(instituteId, responseId, "AI_CALL",
                    booked ? "Agreed to a demo on an AI call" : "Showed interest on an AI call", r.getAiSummary());
            if (done != null) {
                log.info("Call outcome {} for lead {} (no live engine member): {}", r.getDisposition(), responseId,
                        EngagementInterestHandover.describe(done));
            }
        } catch (RuntimeException e) {
            log.warn("Hand-over after the call of lead {} failed: {}", responseId, e.getMessage());
        }
    }

    static boolean isWrongNumber(String disposition) {
        String d = disposition == null ? "" : disposition.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        return d.contains("wrongnumber") || d.contains("wrongperson");
    }

    private void noteRotation(String instituteId, LiveMember member, String disposition) {
        if (actionRepository == null) return;
        try {
            var note = new vacademy.io.admin_core_service.features.engagement.entity.EngagementAction();
            note.setEngineId(member.getEngineId());
            note.setMemberId(member.getMemberId());
            note.setInstituteId(instituteId);
            note.setKind("NO_OP");
            note.setStatus("DONE");
            note.setChannel("AI_CALL");
            note.setRationale("The AI call ended as " + disposition + ": moved the lead to the next phone number "
                    + "the Lead Agent found for this organisation. The engine carries on with it.");
            actionRepository.save(note);
        } catch (RuntimeException e) {
            log.warn("Rotation note not saved for member {}: {}", member.getMemberId(), e.getMessage());
        }
    }

    private static String gistForBooked(AiCallResult r) {
        String summary = r.getAiSummary() == null ? "" : " " + r.getAiSummary().trim();
        String gist = "Confirm the demo with them." + summary;
        return gist.length() <= MAX_GIST_CHARS ? gist : gist.substring(0, MAX_GIST_CHARS);
    }

    /** What the person actually answered: the demo time and the questions they asked live here. */
    static String answersOf(AiCallResult r, String separator) {
        Map<String, Object> qa = r.getExtractedQa();
        if (qa == null || qa.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Object> e : qa.entrySet()) {
            String answer = e.getValue() == null ? "" : String.valueOf(e.getValue()).trim();
            if (answer.isEmpty() || answer.equalsIgnoreCase("null") || answer.equalsIgnoreCase("false")) continue;
            if (shown++ == MAX_ANSWERS) break;
            if (answer.length() > MAX_ANSWER_CHARS) answer = answer.substring(0, MAX_ANSWER_CHARS);
            out.append(separator).append(e.getKey()).append(": ").append(answer);
        }
        return out.toString();
    }
}
