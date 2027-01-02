package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;

import java.time.Instant;
import java.util.List;

/**
 * A lead who shows interest goes to a person (plan D3 / O2): the engine moves it to the list the admin
 * chose for interested leads ({@code channels.interestedListId}), that list's counsellor pool assigns
 * it, and the move takes it out of the AI engines. The counsellor then gets the alert with the lead's
 * own words (EngagementTeamAlertService sends to the lead's owner too).
 *
 * <p>Off for an engine without the setting: its replies keep going to the inbox as before.
 */
@Service
@Slf4j
public class EngagementInterestHandover {

    /** Root key of the engine's channels JSON: the lead list interested leads move to. */
    public static final String SETTING = "interestedListId";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final EngagementActionRepository actionRepository;
    private final EngagementMemberRepository memberRepository;

    /** Lazy: AudienceService reaches the engagement services through its own hooks. */
    @Autowired(required = false)
    @Lazy
    private AudienceService audienceService;

    @Autowired(required = false)
    private EngagementTeamAlertService teamAlertService;

    /** For a hand-over once no engine holds the lead (S2); optional. */
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries replyMemberQueries;

    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository engineRepository;

    public EngagementInterestHandover(EngagementActionRepository actionRepository,
                                      EngagementMemberRepository memberRepository) {
        this.actionRepository = actionRepository;
        this.memberRepository = memberRepository;
    }

    /**
     * Whether the engine's interested-leads list is in force: any engine but an archived one or a draft
     * never launched (an admin may pick a list in a draft and drop it). The SQL reads say the same.
     */
    public static boolean handsOver(EngagementEngine engine) {
        return engine != null && !"ARCHIVED".equals(engine.getStatus()) && !"DRAFT".equals(engine.getStatus())
                && interestedListId(engine) != null;
    }

    /** The engine's interested-leads list, or null when it hands nobody over. */
    public static String interestedListId(EngagementEngine engine) {
        if (engine == null || engine.getChannels() == null || engine.getChannels().isBlank()) return null;
        try {
            JsonNode id = JSON.readTree(engine.getChannels()).path(SETTING);
            return id.isTextual() && !id.asText().isBlank() ? id.asText().trim() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Hands the member's lead over. Records it on the engine's history and alerts the team, the new
     * counsellor included, with what the person said.
     *
     * @param channel    EMAIL / WHATSAPP / AI_CALL
     * @param why        a few words for the history and the alert ("replied by email")
     * @param theirWords what the person said (null for a call)
     * @param alert      false when the caller sends its own alert (a call outcome: one alert per call)
     * @return what was done when the lead was moved; null when the engine hands nobody over, the lead
     * could not be moved (already in the list, opted out, converted...) or anything failed: the caller
     * then handles the reply as before
     */
    public AudienceService.InterestHandover handOver(EngagementEngine engine, String memberId, String channel,
                                                     String why, String theirWords, boolean alert) {
        String listId = interestedListId(engine);
        if (listId == null || audienceService == null || memberId == null) return null;
        EngagementMember member = memberRepository.findById(memberId).orElse(null);
        if (member == null || member.getAudienceResponseId() == null) return null;
        AudienceService.InterestHandover done;
        try {
            done = audienceService.handOverInterestedLead(engine.getInstituteId(), member.getAudienceResponseId(),
                    listId, channel + ": " + why);
        } catch (RuntimeException e) {
            log.warn("Interest handover failed for member {}: {}", memberId, e.getMessage());
            return null;
        }
        if (done == null || !done.moved()) {
            log.info("Interest handover of member {} skipped: {}", memberId, done == null ? "?" : done.skipped());
            return null;
        }
        String to = done.counsellorName() != null ? done.counsellorName()
                : done.counsellorUserId() != null ? "the list's next counsellor" : null;
        Instant now = Instant.now();
        EngagementAction note = new EngagementAction();
        note.setEngineId(engine.getId());
        note.setMemberId(memberId);
        note.setInstituteId(engine.getInstituteId());
        note.setKind("NO_OP");
        note.setStatus("DONE");
        note.setChannel(channel);
        note.setScheduledFor(now);
        note.setRationale(cap("Interested (" + why + "): handed to a person. Moved to \"" + done.listName() + "\""
                + (to != null ? ", assigned to " + to : ", owner unchanged (the list has no counsellor pool)")
                + ". The engine sends nothing more to this lead."
                + (theirWords != null && !theirWords.isBlank() ? " Their message: " + theirWords : "")));
        note.setVariablesJson(markerJson(member.getAudienceResponseId(), done.counsellorUserId(), channel, now));
        String lastSent = lastSentText(memberId);
        EngagementAction saved = actionRepository.save(note);
        if (alert) {
            EngagementAction source = saved != null ? saved : note;
            announce(engine, member, done, "Interested lead", why,
                    why + " and showed interest (engine \"" + engine.getName() + "\")."
                            + (theirWords != null && !theirWords.isBlank() ? "\nTheir message: " + theirWords : "")
                            + (lastSent != null ? "\nWhat the engine last sent them: " + lastSent : ""),
                    "ENGAGEMENT_ACTION", source.getId());
        }
        return done;
    }

    /**
     * O5: after a hand-over, the counsellor is told the lead is theirs and the team who it went to, by bell and
     * email; the lead's journey then says who was assigned and who was emailed, so no step goes unseen.
     *
     * @param what   "Interested lead" or "Demo agreed"
     * @param why    a few words for the journey ("Showed interest on the AI call")
     * @param detail the alert text after the person's name and number
     */
    public void announce(EngagementEngine engine, EngagementMember member, AudienceService.InterestHandover done,
                         String what, String why, String detail, String sourceKind, String sourceId) {
        if (done == null || member == null) return;
        List<String> emailed = teamAlertService == null ? List.of()
                : teamAlertService.notifyInterestedLead(engine, member, sourceKind, sourceId, what,
                        done.counsellorUserId(), done.counsellorName(),
                        EngagementHandoverWatchJob.contactMinutes(engine), detail);
        journey(engine, member.getAudienceResponseId(), done, why, emailed);
    }

    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.timeline.service.TimelineEventService timelineEventService;

    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository audienceResponseRepository;

    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository userLeadProfileRepository;

    /** The hand-over on the lead's journey: who it went to and who was emailed (O5). Best effort. */
    void journey(EngagementEngine engine, String responseId, AudienceService.InterestHandover done, String why,
                 List<String> emailed) {
        if (timelineEventService == null || audienceResponseRepository == null || userLeadProfileRepository == null
                || responseId == null) {
            return;
        }
        try {
            var response = audienceResponseRepository.findById(responseId).orElse(null);
            if (response == null) return;
            String leadUserId = response.getUserId() != null ? response.getUserId() : response.getStudentUserId();
            if (leadUserId == null) return;
            var profile = userLeadProfileRepository.findByUserIdAndInstituteId(leadUserId, engine.getInstituteId())
                    .orElse(null);
            if (profile == null) return;
            String text = journeyText(engine.getName(), done, why, emailed);
            java.util.Map<String, Object> meta = new java.util.HashMap<>();
            meta.put("engine_id", engine.getId());
            meta.put("counselor_id", done.counsellorUserId() != null ? done.counsellorUserId() : "");
            meta.put("emailed", emailed);
            meta.put("trigger", "ENGAGEMENT_INTEREST");
            timelineEventService.logJourneyEvent("USER_LEAD_PROFILE", profile.getId(),
                    vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType.COUNSELOR_ASSIGNED,
                    "SYSTEM", null, null, done.counsellorUserId() != null ? "Interested lead handed over"
                            : "Interested lead NOT assigned", text, meta, leadUserId);
        } catch (RuntimeException e) {
            log.warn("Hand-over journey entry for lead {} failed: {}", responseId, e.getMessage());
        }
    }

    /** "Showed interest on the AI call. Assigned to Nikita by the engine "Vacademy". Emailed: Nikita, Asha." */
    static String journeyText(String engineName, AudienceService.InterestHandover done, String why, List<String> emailed) {
        String who = done.counsellorName() != null && !done.counsellorName().isBlank() ? done.counsellorName()
                : done.counsellorUserId() != null ? "the next counsellor" : null;
        return (why != null && !why.isBlank() ? why + ". " : "")
                + (who != null ? "Assigned to " + who + " by the engine \"" + engineName + "\". "
                               : "Nobody could be assigned: none of the engine's counsellors can take it. ")
                + (emailed == null || emailed.isEmpty() ? "No email could be sent (nobody with an email address)."
                                                        : "Emailed: " + String.join(", ", emailed) + ".");
    }

    /** variables_json key that marks a hand-over note; the first-contact watch (O6) reads these rows. */
    public static final String MARKER = "_handover";

    /** The hand-over note's variables: which lead went to whom, and when (the O6 clock starts here). */
    static String markerJson(String leadRowId, String counsellorUserId, String channel, Instant at) {
        com.fasterxml.jackson.databind.node.ObjectNode n = JSON.createObjectNode();
        n.put(MARKER, "1");
        n.put("leadRowId", leadRowId);
        if (counsellorUserId != null) n.put("counsellorId", counsellorUserId);
        n.put("channel", channel);
        n.put("handedAt", at.toString());
        return n.toString();
    }

    /** The last message the engine sent this member, shortened, so the counsellor knows what they got (O5). */
    String lastSentText(String memberId) {
        try {
            for (EngagementAction a : actionRepository.findTop20ByMemberIdOrderByCreatedAtDesc(memberId)) {
                if (!"SENT".equals(a.getStatus())) continue;
                String body = a.getSentBody() != null && !a.getSentBody().isBlank() ? a.getSentBody() : a.getDraftBody();
                if (body == null || body.isBlank()) {
                    body = a.getTemplateName() != null ? "the WhatsApp template \"" + a.getTemplateName() + "\"" : null;
                }
                if (body == null) continue;
                String flat = body.replaceAll("\\s+", " ").trim();
                String when = a.getDispatchedAt() != null ? " (" + a.getChannel() + ", "
                        + java.time.LocalDate.ofInstant(a.getDispatchedAt(), java.time.ZoneOffset.UTC) + ")" : "";
                return (flat.length() > 300 ? flat.substring(0, 300) + "…" : flat) + when;
            }
        } catch (RuntimeException e) {
            log.debug("Last sent message of member {} not read: {}", memberId, e.getMessage());
        }
        return null;
    }

    /**
     * S2: interest on a call when no engine holds the lead any more (it left, the engine is paused, the
     * call came in on another line). The engine that last worked the lead decides the list. A lead no
     * engine ever worked is left alone: a bulk call campaign has its own follow-up.
     *
     * @return what was done, or null when there is no such engine or the lead could not be moved
     */
    public AudienceService.InterestHandover handOverLead(String instituteId, String responseId, String channel,
                                                         String why, String theirWords) {
        if (replyMemberQueries == null || engineRepository == null || responseId == null) return null;
        List<Object[]> rows = replyMemberQueries.lastMemberInHandingEngine(instituteId, responseId);
        if (rows.isEmpty()) return null;
        String memberId = String.valueOf(rows.get(0)[0]);
        EngagementEngine engine = engineRepository.findById(String.valueOf(rows.get(0)[1])).orElse(null);
        if (engine == null) return null;
        return handOver(engine, memberId, channel, why, theirWords, true);
    }

    /** "Moved to "Interested Leads" and assigned to Nikita." for an alert, from what handOver did. */
    public static String describe(AudienceService.InterestHandover done) {
        if (done == null) return "";
        return "Moved to \"" + done.listName() + "\""
                + (done.counsellorName() != null ? " and assigned to " + done.counsellorName()
                   : done.counsellorUserId() != null ? " and assigned to the list's next counsellor" : "")
                + "; the engine has stopped contacting them.";
    }

    private static String cap(String s) {
        return s == null || s.length() <= 4000 ? s : s.substring(0, 4000) + "…";
    }
}
