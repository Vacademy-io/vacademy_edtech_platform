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
    /**
     * G7: a label that claims a secured slot. "Demo", "Meeting_Requested" or "Demo_Interested" is interest,
     * not a booking; a call-back ("Follow_Up_Scheduled", "Callback_Scheduled") is neither.
     */
    private static final Pattern BOOKED = Pattern.compile("booked|scheduled|appointment|fixed");
    /** "Confirmed" is a booking only about a demo, meeting, visit or slot ("Details_Confirmed" is not). */
    private static final Pattern CONFIRMED_MEETING = Pattern.compile("(?:demo|meeting|visit|slot)\\w*confirmed|confirmed\\w*(?:demo|meeting|visit|slot)");
    private static final Pattern MEETING_WORD = Pattern.compile("demo|meeting|visit");
    private static final Pattern CALLBACK_LABEL = Pattern.compile("callback|callmelater|followup|calllater");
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
        // Interest first: "Interested_Callback" is a hot lead who also wants a call-back.
        if (d.contains("interest")) return Verdict.INTERESTED;
        if (CALLBACK_LABEL.matcher(d).find()) return Verdict.NONE;
        if (BOOKED.matcher(d).find() || CONFIRMED_MEETING.matcher(d).find()) return Verdict.BOOKED;
        return MEETING_WORD.matcher(d).find() || INTEREST_LABEL.matcher(d).find() ? Verdict.INTERESTED : Verdict.NONE;
    }

    /**
     * G7: a booked label counts only with the agreed time the report carries (meetingRequested and a
     * meetingDatetimeIso, which the voice bot keeps only with the caller's quoted yes). Without it the
     * call is interest: a counsellor follows it up, nobody is told a demo was agreed.
     */
    static boolean hasAgreedTime(AiCallResult r) {
        if (r == null || r.getRawPayload() == null || r.getRawPayload().isBlank()) return false;
        try {
            com.fasterxml.jackson.databind.JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(r.getRawPayload());
            return root.path("meetingRequested").asBoolean(false)
                    && !root.path("meetingDatetimeIso").asText("").isBlank();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The call's verdict from its label, else from the interest the provider recorded (S3): a label the
     * agent's author named differently ("Call_Completed") with interest High is still a hot lead. A
     * refusal in the label always wins.
     */
    public static Verdict verdictOf(AiCallResult r) {
        Verdict byLabel = verdict(r.getDisposition());
        if (byLabel == Verdict.BOOKED && !hasAgreedTime(r)) return Verdict.INTERESTED;
        if (byLabel != Verdict.NONE) return byLabel;
        String level = r.getInterestLevel() == null ? ""
                : r.getInterestLevel().replaceAll("[^A-Za-z]", "").toLowerCase(Locale.ROOT);
        String label = r.getDisposition() == null ? ""
                : r.getDisposition().replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        if (NEGATED.matcher(label).find() || OBJECTION.matcher(label).find()
                || level.startsWith("not") || level.startsWith("no")) return Verdict.NONE;
        if (HIGH_INTEREST.matcher(level).find()) return Verdict.INTERESTED;
        // G5 fallback: the voice bot refuses a booking it cannot prove (no resolved time, no quoted yes) and
        // falls back to the agent's interest label. An agent with no such label ("Demo_Booked" but no
        // "Interested") then gets "Incomplete", and a caller who agreed to a demo was lost: no counsellor.
        // A refused booking, or a call the analyser rated hot, from a caller who really talked is interest,
        // for a counsellor to confirm.
        return talked(r) && (bookingRefused(r) || hotRating(r)) ? Verdict.INTERESTED : Verdict.NONE;
    }

    /** At least this many words from the caller: a real conversation, not a hello and a hang-up. */
    static final int ENGAGED_CALLER_WORDS = 15;
    /** The analyser's lead rating (1 to 10) from which a call without a label counts as interest. */
    static final int HOT_LEAD_RATING = 7;

    private static boolean talked(AiCallResult r) {
        return r.getCallerWordCount() != null && r.getCallerWordCount() >= ENGAGED_CALLER_WORDS;
    }

    private static boolean hotRating(AiCallResult r) {
        return r.getLeadRating() != null && r.getLeadRating() >= HOT_LEAD_RATING;
    }

    /** The voice bot downgraded a booking-type label (dispositionDowngradedFrom on the report). */
    static boolean bookingRefused(AiCallResult r) {
        if (r == null || r.getRawPayload() == null || r.getRawPayload().isBlank()) return false;
        try {
            String from = new com.fasterxml.jackson.databind.ObjectMapper().readTree(r.getRawPayload())
                    .path("dispositionDowngradedFrom").asText("");
            return !from.isBlank() && verdict(from) == Verdict.BOOKED;
        } catch (Exception e) {
            return false;
        }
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
        // One alert per call: this one (the handover's own is off, and AiCallFollowThrough.demoAgreed stays
        // quiet when the engine alerts, see alertsTeam).
        var handedOver = engine != null && interestHandover != null
                ? interestHandover.handOver(engine, target.getMemberId(), "AI_CALL",
                        booked ? "Agreed to a demo on the AI call" : "Showed interest on the AI call",
                        withCallbackTime(r), false)
                : null;
        // G6: the counsellor makes the call they asked for: no AI re-dial for them.
        if (handedOver != null) cancelAiCallbacks(instituteId, responseId, userId);
        String followupId = followThrough != null ? followThrough.createHotLeadFollowup(r, responseId, userId,
                instituteId, now, who + ": " + task + answersOf(r, " ")) : null;
        if (engine == null || member == null) return;
        if (handedOver != null) {
            // O5: the counsellor hears the lead is theirs, the team who it went to, and the journey records both.
            interestHandover.announce(engine, member, handedOver, booked ? "Demo agreed" : "Interested lead",
                    booked ? "Agreed to a demo on the AI call" : "Showed interest on the AI call",
                    (booked ? "agreed to a demo" : "showed interest") + " on the AI call of \"" + engine.getName() + "\"."
                            + (r.getAiSummary() != null ? "\n\nSummary: " + r.getAiSummary().trim() : "")
                            + answersOf(r, "\n")
                            + (followupId != null ? "\n\nA follow-up is in the CRM, due now." : "")
                            + (booked ? " The agent told them the team will confirm the demo, so please confirm it today."
                                      : " Please call them while they are interested."),
                    "AI_CALL_RESULT", r.getId());
            log.info("Call outcome {} for member {}: handed over and announced, follow-up {}", r.getDisposition(),
                    target.getMemberId(), followupId);
            return;
        }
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
                    booked ? "Agreed to a demo on an AI call" : "Showed interest on an AI call", withCallbackTime(r));
            if (done != null) {
                cancelAiCallbacks(instituteId, responseId, null);
                log.info("Call outcome {} for lead {} (no live engine member): {}", r.getDisposition(), responseId,
                        EngagementInterestHandover.describe(done));
            }
        } catch (RuntimeException e) {
            log.warn("Hand-over after the call of lead {} failed: {}", responseId, e.getMessage());
        }
    }

    /**
     * G7: whether this call's outcome alert comes from the engine (onCallEnded), so the follow-through's own
     * "demo agreed" alert stays quiet: one alert per call. True when the engine will act on a booked call:
     * a live member holds the lead and the call is not one we broke.
     */
    public boolean alertsTeam(AiCallResult r, String responseId, String userId, String instituteId) {
        if (verdictOf(r) != Verdict.BOOKED || instituteId == null
                || vacademy.io.admin_core_service.features.telephony.core.AiCallOutcomeProcessor.isUntrustworthyCall(r)) {
            return false;
        }
        try {
            String resp = responseId != null ? responseId : "";
            String user = userId != null ? userId : "";
            List<LiveMember> live = r.getCampaignId() == null ? List.of()
                    : memberQueries.findLiveMembersOfLeadForAgent(instituteId, resp, user, r.getCampaignId());
            if (live.isEmpty()) live = memberQueries.findLiveMembersOfLead(instituteId, resp, user);
            return !live.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** The call's summary, with the time they asked to be called, for the counsellor (G6). */
    static String withCallbackTime(AiCallResult r) {
        String summary = r.getAiSummary() == null ? "" : r.getAiSummary().trim();
        String when = r.getCallbackTimeText() == null ? "" : r.getCallbackTimeText().trim();
        if (when.isEmpty()) return summary.isEmpty() ? null : summary;
        return (summary.isEmpty() ? "" : summary + " ") + "They asked to be called: \"" + when + "\".";
    }

    /**
     * G6: whether this call hands the lead to a counsellor: interest (or a demo agreed) on a lead one of
     * whose live engines names a list for interested leads. The call-back they asked for is then the
     * counsellor's, not an AI re-dial.
     */
    public boolean handsOver(AiCallResult r, String responseId, String userId, String instituteId) {
        Verdict v = verdictOf(r);
        if ((v != Verdict.INTERESTED && v != Verdict.BOOKED) || interestHandover == null || instituteId == null) return false;
        try {
            // Only a call an engine placed (a live member of an engine that runs this agent). A campaign or
            // workflow call keeps its AI call-back exactly as before, whatever engines the lead is in.
            for (LiveMember m : engineMembersOfCall(r, responseId, userId, instituteId)) {
                var e = engineRepository.findById(m.getEngineId()).orElse(null);
                if (EngagementInterestHandover.interestedListId(e) != null) return true;
            }
        } catch (Exception e) {
            log.warn("Hand-over check for call {} failed: {}", r.getId(), e.getMessage());
        }
        return false;
    }

    /**
     * Whether an engagement engine placed this call: the lead is a live member of an engine that runs the
     * call's agent. Campaign, workflow and inbound calls are not, and engine-only rules leave them alone.
     */
    public boolean isEngineCall(AiCallResult r, String responseId, String userId, String instituteId) {
        try {
            return !engineMembersOfCall(r, responseId, userId, instituteId).isEmpty();
        } catch (Exception e) {
            log.warn("Engine-call check for call {} failed: {}", r.getId(), e.getMessage());
            return false;
        }
    }

    private List<LiveMember> engineMembersOfCall(AiCallResult r, String responseId, String userId, String instituteId) {
        if (r == null || r.getCampaignId() == null || instituteId == null || (responseId == null && userId == null)) {
            return List.of();
        }
        return memberQueries.findLiveMembersOfLeadForAgent(instituteId, responseId != null ? responseId : "",
                userId != null ? userId : "", r.getCampaignId());
    }

    /** Optional: AI calls still waiting for a lead a counsellor now owns are cancelled (G6). */
    @Autowired(required = false)
    @Lazy
    private vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueService aiCallQueue;

    private void cancelAiCallbacks(String instituteId, String responseId, String userId) {
        if (aiCallQueue == null || (responseId == null && userId == null)) return;
        try {
            // Only the engine's own calls and the AI call-backs it scheduled; a call a person or a campaign
            // queued stays.
            aiCallQueue.cancelEngineCallsAndCallbacks(instituteId, responseId, userId, "Handed to a counsellor, who calls them.");
        } catch (Exception e) {
            log.warn("Could not cancel AI calls for lead {}: {}", responseId, e.getMessage());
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
