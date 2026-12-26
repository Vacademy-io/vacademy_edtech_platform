package vacademy.io.admin_core_service.features.engagement.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementPromptVersion;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAsset;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementPromptVersionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The opt-in AI auto-reply (design D9). For an inbound WhatsApp reply on an autoReply-enabled engine
 * within the 24h window, the reply brain decides ANSWER vs ESCALATE and drafts either way:
 *   - ANSWER   → a kind=REPLY action, auto-claimed + dispatched (free-form session send).
 *   - ESCALATE → a kind=REPLY OPEN task in the inbox (uncertainty / anger / money), for a human.
 *
 * Safety layers on the ONLY autonomous send in the system (each independent of the others):
 *   1. At-most-once per MESSAGE: claimReplyWamidForPhone stamps the wamid on EVERY member matching
 *      the subject in one atomic UPDATE, so the answer count for a message is exactly one even when
 *      candidate ordering flips between sweeps.
 *   2. Lease claim: the member's scheduler lease is taken before the (seconds-long) LLM call, so the
 *      concurrent normal sweep can't double-handle the same reply in that window.
 *   3. Deterministic tripwire: money/anger/legal keywords in the inbound OR drafted text force
 *      ESCALATE regardless of the model's verdict — classifier safety never rests on the LLM alone.
 *   4. Output guard: a drafted reply carrying a link not present in the engine's brief escalates
 *      (an injected/hallucinated URL must never auto-send).
 *   5. Truncation guard: a reply that looks truncated (legacy 100-char previews) escalates — never
 *      auto-answer a message we can only partially read.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementReplyResponder {

    private static final String ACTOR = "ENGAGEMENT_ENGINE";
    private static final int MAX_DRAFT_CHARS = 4000;

    /**
     * Deterministic escalate-now tripwire (design D9: money/anger/legal never auto-answer). Word-ish
     * boundaries; matched case-insensitively against BOTH the inbound reply and the drafted answer.
     * en + common Hinglish transliterations. Deliberately conservative — a false trip just means a
     * human answers, which is the safe direction.
     */
    private static final Pattern ESCALATE_TRIPWIRE = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(refunds?|fees?|payments?|pay(?:ing|s)?|paid|pricing|prices?|discounts?|"
            + "invoices?|bills?|billing|charges?|charged|money|rupees?|rs\\.?|emi|install?ments?|"
            + "cancel(?:s|led|ling|lation)?|complain(?:s|ts?|ed|ing)?|"
            + "angry|furious|frustrated|worst|scam|fraud|cheat(?:ed|s)?|legal|lawyer|court|consumer|sue|"
            + "paisa|paise|wapas)(?:$|[^\\p{L}])|₹");

    /**
     * An unmistakable request to stop (design §10: opt-out must never be auto-answered). The whole
     * message is a STOP-style keyword, or it carries an explicit phrase anywhere. en + Hinglish.
     * Kept narrow on purpose: this opts the person out of every engine, so "I had to stop studying"
     * must not match — that case is caught by STOP_MENTION and goes to a human instead.
     */
    static final Pattern OPT_OUT = Pattern.compile(
            "(?i)^\\W*(stop|stop all|unsubscribe|opt[ -]?out|band karo|mat bhejo|cancel)\\W*$"
            + "|(?:^|[^\\p{L}])(?:unsubscribe|opt[ -]?out"
            + "|stop (?:messaging|sending|texting|contacting|calling|these|this)"
            + "|(?:don'?t|dont|do not|never) (?:message|msg|text|contact|call|disturb) me"
            + "|remove (?:me|my number)"
            + "|(?:message|messages|msg|msgs|sms) (?:mat|band|na) (?:karo|kijiye|bhejo|bhejiye)"
            + "|mat bhejo|band karo|band kar do)(?:$|[^\\p{L}])");

    /**
     * The unsubscribe line of our own cold emails. A reply can still carry it when the client quoted
     * our mail in a way EmailReplyText could not cut, and it must not read as the person opting out.
     */
    static final Pattern OWN_UNSUBSCRIBE_LINE = Pattern.compile("(?i)don['\u2019]?t want these\\?\\s*unsubscribe");

    /** Mentions stopping or disinterest without an explicit opt-out: a human reads it, never the bot. */
    static final Pattern STOP_MENTION = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(stop|stopped|not interested|no interest|leave me|spam"
            + "|interested nahi|interest nahi|nahi chahiye|call mat (?:karo|karna|kijiye)|disturb mat)(?:$|[^\\p{L}])");

    /**
     * The whole message is a plain "not interested" (en + Hinglish), with at most a greeting or a
     * "sorry / thanks / sir" around it. This is the high-confidence case the design lets exit the
     * lead; anything longer or qualified ("not interested in the morning batch", "abhi nahi")
     * stays a STOP_MENTION for a human to read.
     */
    static final Pattern NOT_INTERESTED_CLEAR = Pattern.compile(
            "(?i)^\\W*(?:(?:no|nope|nahi|nhi|sorry|thanks|thank you|thanku|ok|okay|sir|mam|ma'am|madam|ji|bhai)\\W+)*"
            + "(?:i am |i'm |im |we are |we're )?"
            + "(?:not interested|not intrested|no interest|interested nahi(?: hai| hu| hoon| hun| hain)?"
            + "|interest nahi(?: hai| hain)?|nahi chahiye|mujhe nahi chahiye|zarurat nahi(?: hai)?)"
            + "(?:\\W+(?:sorry|thanks|thank you|thanku|sir|mam|ma'am|madam|ji|bhai|bye))*\\W*$");

    /**
     * Asks for a call: "call me back", "please call me", "I am waiting for a call", "can I talk on
     * call", "call karo". A person (or the engine's AI call) answers it: an auto-reply would promise a
     * call nobody schedules. en + Hinglish. Use {@link #isCallRequest}, which also rules out "don't
     * call me".
     */
    static final Pattern CALLBACK = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(call (?:me|us)|please call|call back|callback"
            + "|(?:give|gimme) (?:me )?a call"
            + "|(?:can|could|would|will) (?:you|someone|somebody|anyone) (?:please )?(?:call|phone|ring)"
            + "|(?:phone|ring) me"
            + "|waiting for (?:a |your |the )?(?:phone )?call"
            + "|(?:talk|speak|chat) (?:on|over|via|through) (?:a |the )?(?:call|phone)"
            + "|(?:want|need|prefer|like) (?:a |to )?(?:call|talk on call|speak on call)"
            + "|(?:call|phone) (?:karo|karna|kijiye|kar do|kar dena|kr do)"
            + "|(?:baad|bad) (?:mein|me|main) (?:call|phone|baat)|kal (?:call|phone|baat))(?:$|[^\\p{L}])");

    /** "don't call", "never phone", "no call", "do not ring": a refusal, whatever else the text says. */
    private static final Pattern NO_CALL = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(?:don'?t|dont|do not|never|no|not|stop|mat|nahi|na)\\W+(?:\\w+\\W+){0,2}(?:call|phone|ring)");

    /**
     * Shows interest (D3, 2026-12-24): asks for the brochure, details, the price, a demo or a call, or says
     * they are interested. en + Hinglish. Read with {@link #showsInterest}, which rules out a stop, a
     * refusal and a dispute. A false match hands a lead to a counsellor early, the safe direction.
     */
    static final Pattern INTEREST_SHOWN = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(interested|intrested|brochure|broucher|brochur|catalogue|prospectus|details?"
            + "|more info(?:rmation)?|information|price|prices|pricing|fees?|cost|charges|plans?|quotation|quote"
            + "|demo|trial|presentation|deck|send (?:me|us)|share (?:the |your )?\\w+|contact me|reach me"
            + "|my (?:number|no|cell|mobile|phone)|whatsapp me|kitna|kitne|kya rate|rate kya|bhejo|bhej do"
            + "|bataiye|batao|jankari|detail)(?:$|[^\\p{L}])");

    /** A money dispute or a complaint, not a pricing question: these stay with whoever handles them. */
    static final Pattern MONEY_DISPUTE = Pattern.compile(
            "(?i)(?:^|[^\\p{L}])(refunds?|cancel(?:s|led|ling|lation)?|complain(?:s|ts?|ed|ing)?|charged|"
            + "angry|furious|frustrated|worst|scam|fraud|cheat(?:ed|s)?|legal|lawyer|court|consumer|sue|wapas)"
            + "(?:$|[^\\p{L}])");

    /** Interest that goes to a counsellor: an interest word or a call request, no stop, no dispute. */
    static boolean showsInterest(String text) {
        if (text == null || text.isBlank()) return false;
        if (OPT_OUT.matcher(text).find() || STOP_MENTION.matcher(text).find()
                || NOT_INTERESTED_CLEAR.matcher(text).find() || MONEY_DISPUTE.matcher(text).find()) {
            return false;
        }
        return isCallRequest(text) || INTEREST_SHOWN.matcher(text).find();
    }

    /** True when the message asks to be called (and does not refuse calls or ask to stop). */
    static boolean isCallRequest(String text) {
        return text != null && CALLBACK.matcher(text).find() && !NO_CALL.matcher(text).find()
                && !OPT_OUT.matcher(text).find() && !STOP_MENTION.matcher(text).find();
    }

    /**
     * Links in a drafted auto-answer: schemed URLs, www.-prefixed, AND bare domain/path tokens
     * (LLMs commonly emit "vacademy.io/join" without a scheme). Labels must be >=2 chars so "i.e"
     * / "e.g" don't trip. A false trip merely escalates — the safe direction.
     */
    private static final Pattern URL_IN_REPLY = Pattern.compile(
            "(?i)(?:https?://|www\\.)\\S+|\\b[a-z0-9-]{2,}(?:\\.[a-z0-9-]{2,})+(?:/\\S*)?");

    private final EngagementMemberRepository memberRepository;
    private final EngagementEngineRepository engineRepository;
    private final EngagementPromptVersionRepository promptRepository;
    private final EngagementActionRepository actionRepository;
    private final EngagementReplyBrain replyBrain;
    private final EngagementDispatcher dispatcher;

    @Value("${engagement.task.expire-hours:72}")
    private int taskExpireHours;

    @Value("${engagement.sweep.lease-minutes:15}")
    private int leaseMinutes;

    /**
     * Members reached at a phone regardless of auto-reply. Field-injected and optional so the
     * constructor stays as it was; without it the no-auto-reply stop path is skipped.
     */
    @Autowired(required = false)
    private EngagementReplyMemberQueries replyMemberQueries;

    /** The engine's assets and the team alert for anything that needs a person. Optional like the rest. */
    @Autowired(required = false)
    private EngagementAssetService assetService;

    @Autowired(required = false)
    private EngagementTeamAlertService teamAlertService;

    /** The institute's senders, to answer an email from the address it came in to; optional like the rest. */
    @Autowired(required = false)
    private EngagementChannelReadiness channelReadiness;

    /** A callback request becomes an AI call proposal; both optional like the rest. */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private EngagementCrmActionService crmActions;

    @Autowired(required = false)
    private EngagementCoordinationService coordination;

    /** Most files one reply may carry; the model is told 3, this is the server-side cap. */
    private static final int MAX_ATTACHMENTS = 3;

    /** CRM mirror and exits for opt-out / not interested. Optional so the constructor stays as it was. */
    @Autowired(required = false)
    private EngagementLeadOutcomeService outcomeService;

    /** A reply about a meeting the person already has (reschedule / cancel) — see that class. */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private EngagementMeetingIntentService meetingIntents;

    /** An interested person goes to a counsellor (channels.interestedListId); optional like the rest. */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private EngagementInterestHandover interestHandover;

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /** Handle one inbound reply. Returns true if it produced a reply action (answered or escalated). */
    public boolean handleReply(String instituteId, String phone, String replyText, String wamid) {
        if (wamid == null || wamid.isBlank()) return false; // no stable id → can't dedup → skip
        String phone10 = last10(phone);
        if (phone10 == null || replyText == null || replyText.isBlank()) return false;
        // Before the member lookup: a booked meeting usually ended the person's membership.
        if (handledAsMeetingReply(instituteId, "WHATSAPP", phone10, null, replyText, wamid)) return true;

        Instant now = Instant.now();
        List<EngagementMemberRepository.AutoReplyCandidate> candidates =
                memberRepository.findAutoReplyCandidates(instituteId, phone10, now);
        if (candidates.isEmpty()) {
            // No engine will auto-answer this number (auto-reply off, kill switch on, dry run).
            // A request to stop must still be honoured on every engine.
            return handleStopWithoutAutoReply(instituteId, phone10, replyText, wamid, now);
        }

        // THE at-most-once gate on this MESSAGE: an (institute, wamid) set insert — exactly one
        // caller across sweeps/replicas/interleavings ever wins. The per-member stamp below is a
        // single slot and can be re-claimed when the member set changes between overlapping sweeps;
        // the set cannot.
        if (memberRepository.claimHandledReply(instituteId, wamid, now) == 0) return false;
        // Secondary marker on all matching members (observability + legacy dedup path).
        memberRepository.claimReplyWamidForPhone(instituteId, phone10, wamid, now);

        // Answer with ONE engine — the most recently engaged (query orders by last_decided_at DESC).
        EngagementMemberRepository.AutoReplyCandidate cand = candidates.get(0);
        try {
            return respond(instituteId, phone10, replyText, cand, now);
        } catch (RuntimeException e) {
            // The wamid is already claimed, so no later sweep re-reads this message. Surface it through
            // the unanswered-reply wake (a human task within minutes) rather than losing it.
            memberRepository.markReplyUnhandled(cand.getMemberId(), now.plus(Duration.ofMinutes(leaseMinutes)), now);
            throw e;
        }
    }

    private boolean respond(String instituteId, String phone10, String replyText,
                            EngagementMemberRepository.AutoReplyCandidate cand, Instant now) {
        EngagementEngine engine = engineRepository.findById(cand.getEngineId()).orElse(null);
        if (engine == null) {
            // We consumed the wamid but can't answer: nudge the member due so the normal sweep
            // surfaces the reply to a human soon — never let it sit dark until cadence elapses.
            memberRepository.markReplyUnhandled(cand.getMemberId(), now.plus(Duration.ofMinutes(leaseMinutes)), now);
            return false;
        }
        EngagementPromptVersion prompt = promptRepository
                .findTopByEngineIdAndStatusOrderByVersionDesc(engine.getId(), "ACTIVE").orElse(null);

        // They asked us to stop: no AI answer, and no engine of this institute messages them again.
        // Before this, "please stop messaging me" could be auto-answered and the member stayed ACTIVE,
        // so the proactive templates kept coming (the WABA-quality risk in design §10).
        if (OPT_OUT.matcher(replyText).find()) {
            List<EngagementReplyMemberQueries.LiveMember> reached = liveByPhone(instituteId, phone10);
            int stopped = memberRepository.optOutByPhone(instituteId, phone10, now);
            if (outcomeService != null) outcomeService.mirrorOptOut(instituteId, reached, "WHATSAPP", replyText);
            EngagementAction note = new EngagementAction();
            note.setEngineId(engine.getId());
            note.setMemberId(cand.getMemberId());
            note.setInstituteId(instituteId);
            note.setPromptVersionId(prompt != null ? prompt.getId() : null);
            note.setKind("REPLY");
            note.setActionType("SEND_MESSAGE");
            note.setChannel("WHATSAPP");
            note.setStatus("OPEN");
            note.setRationale(cap("Asked to stop messages — opted out of " + stopped
                    + " engine membership(s) for this number. No auto-reply was sent. Their message: " + replyText));
            note.setPriority(BigDecimal.valueOf(85));
            note.setScheduledFor(now);
            note.setExpiresAt(now.plus(Duration.ofHours(taskExpireHours)));
            actionRepository.save(note);
            log.info("Opt-out reply for member {}: {} membership(s) opted out", cand.getMemberId(), stopped);
            return true;
        }
        // A plain "not interested": the lead leaves every engine it is in as a lead, and the CRM
        // status follows. No AI answer. A learner engine keeps them: the escalation below handles it.
        if (NOT_INTERESTED_CLEAR.matcher(replyText).find() && outcomeService != null) {
            List<EngagementReplyMemberQueries.LiveMember> reached = liveByPhone(instituteId, phone10);
            List<EngagementReplyMemberQueries.LiveMember> left =
                    outcomeService.exitNotInterested(instituteId, reached, "WHATSAPP", replyText, now);
            if (left.stream().anyMatch(m -> m.getMemberId().equals(cand.getMemberId()))) return true;
        }
        // Asking for a meeting: the engine books it on its booking page (or offers free slots).
        if (meetingIntents != null) {
            EngagementMember asking = memberRepository.findById(cand.getMemberId()).orElse(null);
            if (asking != null && bookedFromReply(engine, asking.getId(), asking.getUserId(),
                    asking.getAudienceResponseId(), "WHATSAPP", replyText)) {
                return true;
            }
        }
        // Hold the member for the LLM window. The hold fails only if a proactive decision holds them
        // right now; answering as well would send two messages at once (the old lease claim was
        // ignored when it failed), so a human answers this one instead.
        if (memberRepository.holdForReply(cand.getMemberId(), now, now.plus(Duration.ofMinutes(leaseMinutes))) == 0) {
            createEscalationTask(engine, cand, prompt, null, now, "concurrent-decision",
                    "A proactive message for this person was being decided at the same moment. Answer this "
                    + "reply manually so they do not get two messages. Their message: " + replyText);
            return true;
        }

        String compiled = prompt != null && prompt.getCompiledText() != null
                ? prompt.getCompiledText() : (engine.getObjective() != null ? engine.getObjective() : engine.getName());

        List<EngagementAsset> assets = assetService != null ? assetService.list(engine.getId()) : List.of();
        // A link the model repeats from a asset is as grounded as one in the brief.
        StringBuilder grounding = new StringBuilder(compiled);
        for (EngagementAsset a : assets) grounding.append('\n').append(a.getUrl());
        String groundTruth = grounding.toString();

        // Q7: answer in the language they wrote in, and remember it for the engine's next messages.
        String leadLanguage = rememberLanguage(cand.getMemberId(), replyText, now);

        EngagementReplyBrain.ReplyDecision decision;
        try {
            decision = replyBrain.decide(engine, compiled, replyText, assets, leadLanguage);
        } catch (Exception e) {
            // Brain failure must not swallow the reply: leave it as an escalated task so a human sees it.
            log.warn("Reply brain failed for engine {} — escalating to a human task: {}", engine.getId(), e.getMessage());
            decision = new EngagementReplyBrain.ReplyDecision("ESCALATE", null,
                    "Auto-reply unavailable — please answer manually.", "other");
        }

        // No person wrote it: nothing to answer and nobody to tell. Kept as a closed record, which also
        // carries the tokens this decision used.
        if (decision.isAutomated()) {
            EngagementAction ignored = new EngagementAction();
            ignored.setEngineId(engine.getId());
            ignored.setMemberId(cand.getMemberId());
            ignored.setInstituteId(instituteId);
            ignored.setPromptVersionId(prompt != null ? prompt.getId() : null);
            ignored.setKind("NO_OP");
            ignored.setStatus("DONE");
            ignored.setRationale(cap("Automated message, nothing sent: " + decision.reason()
                    + " Their message: " + replyText));
            EngagementLlmUsage.applyTo(decision.usage(), ignored);
            actionRepository.save(ignored);
            long cadenceHours = engine.getCadenceHours() != null ? Math.max(engine.getCadenceHours(), 1) : 72;
            memberRepository.markReplyHandled(cand.getMemberId(), now, now.plus(Duration.ofHours(cadenceHours)));
            return true;
        }

        // Deterministic server-side backstops — they override an ANSWER verdict, never trust it alone.
        if (decision.isAnswer()) {
            String override = escalationOverride(replyText, decision.reply(), groundTruth);
            if (override != null) {
                log.info("Auto-reply overridden to ESCALATE for member {}: {}", cand.getMemberId(), override);
                decision = new EngagementReplyBrain.ReplyDecision("ESCALATE", decision.reply(), override, "tripwire",
                        List.of(), null, decision.usage());
            }
        }

        // Attachments: the model names assets ids, the server decides which are real. An id from another
        // engine (or invented) resolves to nothing. An answer that promised a file we cannot attach
        // would be a lie, so it becomes a missing-material escalation instead.
        List<EngagementAsset> attach = assetService == null ? List.of()
                : assetService.resolve(engine.getId(), decision.assetIds()).stream().limit(MAX_ATTACHMENTS).toList();
        if (decision.isAnswer() && decision.assetIds() != null && !decision.assetIds().isEmpty() && attach.isEmpty()) {
            decision = new EngagementReplyBrain.ReplyDecision("ESCALATE", decision.reply(),
                    "The reply promised material that is not in the assets.", "missing_material",
                    List.of(), decision.requestedMaterial() != null ? decision.requestedMaterial() : "the material they asked for",
                    decision.usage());
        }

        EngagementAction action = new EngagementAction();
        action.setEngineId(engine.getId());
        action.setMemberId(cand.getMemberId());
        action.setInstituteId(instituteId);
        action.setPromptVersionId(prompt != null ? prompt.getId() : null);
        action.setKind("REPLY");
        action.setActionType("SEND_MESSAGE");
        action.setChannel("WHATSAPP");
        action.setStatus("OPEN");
        action.setDraftBody(cap(decision.reply()));
        if (!attach.isEmpty()) {
            try {
                action.setVariablesJson(JSON.writeValueAsString(java.util.Map.of(
                        EngagementDispatcher.VAR_ASSET_IDS,
                        String.join(",", attach.stream().map(EngagementAsset::getId).toList()))));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException(e); // a map of two strings always serializes
            }
        }
        action.setRationale(cap(decision.isAnswer() ? decision.reason()
                : "Escalated (" + (decision.escalationType() != null ? decision.escalationType() : "review") + "): "
                        + decision.reason()));
        // Escalations rank above auto-answers in the human inbox — money/anger/uncertainty need eyes.
        action.setPriority(BigDecimal.valueOf(decision.isAnswer() ? 60 : decision.isMissingMaterial() ? 90 : 85));
        action.setScheduledFor(now);
        action.setExpiresAt(now.plus(Duration.ofHours(taskExpireHours)));
        EngagementLlmUsage.applyTo(decision.usage(), action);
        action = actionRepository.save(action);
        // An interested person goes to a counsellor (handOverIfInterested below), who makes the call:
        // no AI callback for them then.
        boolean goesToCounsellor = interestHandover != null
                && EngagementInterestHandover.interestedListId(engine) != null
                && (showsInterest(replyText) || decision.isMissingMaterial());
        if (!decision.isAnswer() && isCallRequest(replyText) && !goesToCounsellor) {
            proposeCallbackCall(engine, cand.getMemberId(), replyText, now);
        }

        boolean settled = false; // true = answered (SENT) or a human-visible task exists for this reply
        if (decision.isAnswer()) {
            // NOTE (intentional, product decision 2026-07-18): auto-replies are NOT credit-gated —
            // unlike the proactive dispatch path (EngagementDispatchJob.dispatchOne, which runs the
            // affordability gate + circuit breaker). Gating them would ghost a paying customer's own
            // question when the institute's AI credits run dry. The kill switch (auto_send_killed,
            // honored via findAutoReplyCandidates) is the emergency stop for this path.
            // Pricing decision 2026-11-03 (V641): a SENT reply IS charged one message credit, after
            // the send, by EngagementDispatchJob.reconcileBilling (allow_negative, so it never blocks
            // the reply), and its AI decision tokens by EngagementBillingJob. Do NOT add a credit gate
            // here.
            // Auto-send: claim (OPEN→DISPATCHING) then dispatch the free-form reply.
            if (actionRepository.claimForDispatch(action.getId(), instituteId, now) == 1) {
                EngagementAction claimed = actionRepository.findById(action.getId()).orElse(action);
                try {
                    EngagementAction result = dispatcher.dispatchClaimed(claimed, null, ACTOR);
                    if ("SENT".equals(result.getStatus())) {
                        settled = true;
                    } else if ("FAILED".equals(result.getStatus())) {
                        // Unknown-outcome failure. Never auto-retry (the send may have landed) — but
                        // never leave it invisible either: create a DETERMINISTIC escalation task so
                        // a human always sees this reply, regardless of the sweep or the LLM's mood.
                        createEscalationTask(engine, cand, prompt, decision.reply(), now, "send-failure",
                                "Auto-answer failed to send (attempt logged as FAILED, correlation "
                                + action.getId() + "). Check the ledger before re-sending, then reply manually.");
                        settled = true;
                    }
                } catch (VacademyException rejected) {
                    // SendRejected (window closed / too long / no phone): the action was returned to
                    // OPEN — already a visible inbox task a human can fix and send. That IS the
                    // resolution for this reply.
                    log.info("Auto-reply rejected pre-send for member {} — task left OPEN: {}",
                            cand.getMemberId(), rejected.getMessage());
                    settled = true;
                } catch (Exception e) {
                    log.warn("Auto-reply send failed for member {}: {}", cand.getMemberId(), e.getMessage());
                }
            }
            // claimForDispatch == 0: someone else grabbed the just-created task — leave unsettled;
            // the nudge below keeps the reply alive if they don't finish.
            // D3: the answer went out (the one immediate answer); an interested person now goes to a
            // counsellor and the engine stops.
            if (goesToCounsellor && settled) {
                interestHandover.handOver(engine, cand.getMemberId(), "WHATSAPP", "They replied on WhatsApp",
                        replyText, true);
            }
        } else {
            settled = true; // the escalated OPEN task IS the resolution — a human answers via /send
            // D3: an interested person goes to a counsellor, whose alert carries these words.
            boolean handed = goesToCounsellor && interestHandover.handOver(engine, cand.getMemberId(), "WHATSAPP",
                    "They replied on WhatsApp", replyText, true) != null;
            if (!handed && teamAlertService != null) {
                // The task is the durable record; people are told now, not when they next open the inbox.
                var alertMember = memberRepository.findById(cand.getMemberId()).orElse(null);
                if (alertMember != null) {
                    if (decision.isMissingMaterial()) {
                        teamAlertService.notifyMissing(engine, alertMember, action, decision.requestedMaterial(), replyText);
                    } else {
                        teamAlertService.notifyEscalated(engine, alertMember, action, decision.reason(), replyText);
                    }
                }
            }
        }

        if (settled) {
            // Stamp the member as freshly decided so the normal sweep doesn't ALSO wake it on this
            // same reply and create a duplicate reply-response task.
            long cadence = engine.getCadenceHours() != null ? Math.max(engine.getCadenceHours(), 1) : 72;
            memberRepository.markReplyHandled(cand.getMemberId(), now, now.plus(Duration.ofHours(cadence)));
        } else {
            // Unsettled: pull the member due soon WITHOUT advancing last_decided_at. Crucial when the
            // member wasn't due (follow-up reply inside an open window → no promote, no lease): the
            // unanswered-reply wake then surfaces a HUMAN task in ~minutes, not at cadence (days).
            memberRepository.markReplyUnhandled(cand.getMemberId(), now.plus(Duration.ofMinutes(leaseMinutes)), now);
        }
        return true;
    }

    /** A deterministic, human-visible escalation task for a reply the auto-send could not settle. */
    /**
     * A reply that no engine auto-answers. Only a request to stop is acted on here; every other
     * reply is surfaced by the sweep as before (the reply job already pulled the member due).
     * A clear opt-out opts the number out of every engine of the institute and leaves a note in the
     * inbox. A softer mention ("not interested", "stop") or a request to be called back becomes a
     * human task, and the matching members are marked handled so the sweep does not draft a fresh
     * proactive message meanwhile.
     */
    boolean handleStopWithoutAutoReply(String instituteId, String phone10, String replyText,
                                       String wamid, Instant now) {
        boolean optOut = OPT_OUT.matcher(replyText).find();
        boolean stopMention = !optOut && (STOP_MENTION.matcher(replyText).find()
                || NOT_INTERESTED_CLEAR.matcher(replyText).find());
        boolean callback = !optOut && !stopMention && isCallRequest(replyText);
        boolean interest = !optOut && !stopMention && !callback && showsInterest(replyText);
        if (replyMemberQueries == null) return false;
        if (!optOut && !stopMention && !callback && !interest) {
            // Nothing for this path; the sweep surfaces it, except for the two cases nothing else reads:
            // a holdout member (X6) and a lead already handed to a counsellor (O4).
            return answerHoldoutReply(instituteId, phone10, replyText, wamid, now)
                    || forwardToCounsellor(instituteId, phone10, null, "WHATSAPP", replyText, wamid, now);
        }

        List<EngagementReplyMemberQueries.LiveMember> live =
                replyMemberQueries.findLiveMembersByPhone(instituteId, phone10);
        if (live.isEmpty()) {
            // No engine holds them: a lead handed to a counsellor writes to that counsellor (O4).
            return !optOut && forwardToCounsellor(instituteId, phone10, null, "WHATSAPP", replyText, wamid, now);
        }
        // D3: a call request or interest goes to a counsellor when the engine names an interested-leads list.
        EngagementEngine handingEngine = (callback || interest) && interestHandover != null
                ? engineRepository.findById(live.get(0).getEngineId()).orElse(null) : null;
        boolean handsOver = handingEngine != null && EngagementInterestHandover.interestedListId(handingEngine) != null;
        // Interest alone is only this path's business when it hands over; otherwise the engine's normal
        // check reads it, as before (a holdout member's never is: a person answers it, X6).
        if (interest && !handsOver) return answerHoldoutReply(instituteId, phone10, replyText, wamid, now);
        if (memberRepository.claimHandledReply(instituteId, wamid, now) == 0) return false;
        if (handsOver && interestHandover.handOver(handingEngine, live.get(0).getMemberId(), "WHATSAPP",
                callback ? "They asked on WhatsApp to be called" : "They replied on WhatsApp", replyText, true) != null) {
            for (EngagementReplyMemberQueries.LiveMember m : live) {
                long cadence = m.getCadenceHours() != null ? Math.max(m.getCadenceHours(), 1) : 72;
                memberRepository.markReplyHandled(m.getMemberId(), now, now.plus(Duration.ofHours(cadence)));
            }
            return true;
        }

        EngagementReplyMemberQueries.LiveMember target = live.get(0);
        EngagementAction note = new EngagementAction();
        note.setEngineId(target.getEngineId());
        note.setMemberId(target.getMemberId());
        note.setInstituteId(instituteId);
        note.setKind("REPLY");
        note.setActionType("SEND_MESSAGE");
        note.setChannel("WHATSAPP");
        note.setStatus("OPEN");
        note.setPriority(BigDecimal.valueOf(85));
        note.setScheduledFor(now);
        note.setExpiresAt(now.plus(Duration.ofHours(taskExpireHours)));

        if (optOut) {
            int stopped = memberRepository.optOutByPhone(instituteId, phone10, now);
            if (outcomeService != null) outcomeService.mirrorOptOut(instituteId, live, "WHATSAPP", replyText);
            note.setRationale(cap("Asked to stop messages — opted out of " + stopped
                    + " engine membership(s) for this number. No auto-reply was sent. Their message: " + replyText));
            actionRepository.save(note);
            log.info("Opt-out reply (no auto-reply engine) for member {}: {} membership(s) opted out",
                    target.getMemberId(), stopped);
            return true;
        }

        // A plain "not interested" ends the lead's place in its engines. Whoever it does not end
        // (a learner engine) still gets the human item below.
        if (stopMention && NOT_INTERESTED_CLEAR.matcher(replyText).find() && outcomeService != null) {
            List<EngagementReplyMemberQueries.LiveMember> left =
                    outcomeService.exitNotInterested(instituteId, live, "WHATSAPP", replyText, now);
            if (!left.isEmpty()) {
                java.util.Set<String> gone = new java.util.HashSet<>();
                left.forEach(m -> gone.add(m.getMemberId()));
                live = live.stream().filter(m -> !gone.contains(m.getMemberId())).toList();
                if (live.isEmpty()) return true;
                target = live.get(0);
                note.setEngineId(target.getEngineId());
                note.setMemberId(target.getMemberId());
            }
        }

        note.setRationale(cap(interest
                ? "Escalated (interested): they replied with interest and could not be handed over on its own "
                        + "(it may already be with a counsellor). Contact them. Their message: " + replyText
                : callback
                ? "Escalated (callback): they asked to be called back. Schedule the call; the engine "
                        + "drafts nothing new for them until its next check. Their message: " + replyText
                : "Escalated (stop-mention): they may be asking to stop or saying they are not "
                        + "interested. Read it before anyone messages them again. Their message: " + replyText));
        EngagementAction savedNote = actionRepository.save(note);
        if (callback) {
            proposeCallbackCall(engineRepository.findById(target.getEngineId()).orElse(null),
                    target.getMemberId(), replyText, now);
        }
        alertReplyWaiting(target, savedNote != null ? savedNote : note,
                interest ? "they replied with interest" : callback ? "they asked to be called back"
                        : "they may be asking to stop or are not interested", replyText);
        for (EngagementReplyMemberQueries.LiveMember m : live) {
            long cadence = m.getCadenceHours() != null ? Math.max(m.getCadenceHours(), 1) : 72;
            memberRepository.markReplyHandled(m.getMemberId(), now, now.plus(Duration.ofHours(cadence)));
        }
        return true;
    }

    /**
     * X6: the holdout group is "no proactive touches", never "ignore their messages". Holdout members
     * get no auto-answer and the sweep never wakes them, so their WhatsApp message becomes a task for a
     * person here, with an alert. Not for someone an ordinary member of another engine also reaches:
     * that member's engine surfaces the message.
     *
     * @return true when a task was made
     */
    boolean answerHoldoutReply(String instituteId, String phone10, String replyText, String wamid, Instant now) {
        List<EngagementReplyMemberQueries.LiveMember> holdouts;
        try {
            holdouts = replyMemberQueries.findLiveHoldoutMembersByPhone(instituteId, phone10);
        } catch (RuntimeException e) {
            log.warn("Holdout lookup failed in institute {}: {}", instituteId, e.getMessage());
            return false;
        }
        if (holdouts.isEmpty()) return false;
        // Someone an ordinary member also reaches is surfaced by that member's engine (the sweep already
        // pulled it forward). Read only for holdout phones, which are few.
        java.util.Set<String> holdoutIds = new java.util.HashSet<>();
        holdouts.forEach(h -> holdoutIds.add(h.getMemberId()));
        for (EngagementReplyMemberQueries.LiveMember m : replyMemberQueries.findLiveMembersByPhone(instituteId, phone10)) {
            if (!holdoutIds.contains(m.getMemberId())) return false;
        }
        if (memberRepository.claimHandledReply(instituteId, wamid, now) == 0) return false;
        EngagementReplyMemberQueries.LiveMember target = holdouts.get(0);
        EngagementAction note = new EngagementAction();
        note.setEngineId(target.getEngineId());
        note.setMemberId(target.getMemberId());
        note.setInstituteId(instituteId);
        note.setKind("REPLY");
        note.setActionType("SEND_MESSAGE");
        note.setChannel("WHATSAPP");
        note.setStatus("OPEN");
        note.setPriority(BigDecimal.valueOf(80));
        note.setScheduledFor(now);
        note.setExpiresAt(now.plus(Duration.ofHours(taskExpireHours)));
        note.setRationale(cap("Replied on WhatsApp. They are in this engine's holdout group, so the engine never "
                + "writes to them first and does not answer them: please answer them yourself. Their message: "
                + replyText));
        EngagementAction saved = actionRepository.save(note);
        alertReplyWaiting(target, saved != null ? saved : note, "they replied on WhatsApp (holdout group)", replyText);
        log.info("Holdout member {} replied: task made for a person", target.getMemberId());
        return true;
    }

    /**
     * O4: a lead handed to a counsellor is out of every engine, so the AI does not answer them; what they
     * write goes to their counsellor as an alert (bell and email). Without a counsellor, to the people the
     * handing engine alerts. Once per message.
     *
     * @return true when someone was told
     */
    boolean forwardToCounsellor(String instituteId, String phone10, String email, String channel, String text,
                                String dedupKey, Instant now) {
        if (teamAlertService == null || dedupKey == null || dedupKey.isBlank()) return false;
        List<Object[]> rows;
        try {
            rows = phone10 != null ? replyMemberQueries.findHandedOverLeadByPhone(instituteId, phone10)
                    : email != null ? replyMemberQueries.findHandedOverLeadByEmail(instituteId, email) : List.of();
        } catch (RuntimeException e) {
            log.warn("Handed-over lead lookup failed in institute {}: {}", instituteId, e.getMessage());
            return false;
        }
        if (rows.isEmpty()) return false;
        Object[] lead = rows.get(0);
        if (memberRepository.claimHandledReply(instituteId, dedupKey, now) == 0) return false;
        teamAlertService.notifyCounsellorOfMessage(instituteId, str(lead[0]), str(lead[1]), str(lead[2]), str(lead[3]),
                phone10 != null ? phone10 : email, channel, text);
        return true;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    /**
     * A callback request also proposes an AI call (an inbox task, or run on its own when the engine
     * allows it). The escalation and team alert stay; this never fails the reply.
     */
    private void proposeCallbackCall(EngagementEngine engine, String memberId, String replyText, Instant now) {
        if (crmActions == null || engine == null) return;
        try {
            EngagementMember member = memberRepository.findById(memberId).orElse(null);
            if (member == null) return;
            String hold = coordination != null ? coordination.sendHold(member, now) : null;
            crmActions.proposeCallback(engine, member, replyText, hold);
        } catch (Exception e) {
            log.warn("Callback from member {}: AI call not proposed: {}", memberId, e.getMessage());
        }
    }

    /** An email reply raises one alert per conversation in this window; later ones only join the inbox. */
    static final long REPLY_ALERT_QUIET_HOURS = 24;

    /** The task is the durable record; people are told now, as for an escalated WhatsApp reply. */
    private void alertReplyWaiting(EngagementReplyMemberQueries.LiveMember target, EngagementAction task,
                                   String reason, String body) {
        if (teamAlertService == null) return;
        var engine = engineRepository.findById(target.getEngineId()).orElse(null);
        var member = memberRepository.findById(target.getMemberId()).orElse(null);
        if (engine == null || member == null) return;
        teamAlertService.notifyEscalated(engine, member, task, reason, body);
    }

    /**
     * One inbound email (design: email replies are read like WhatsApp ones). There is no email
     * auto-reply, so a person always answers, except for the two clear cases:
     *   - an opt-out (in the body or the subject) opts the person out of every engine reached at
     *     this address, mirrors it into the CRM and leaves a note;
     *   - a plain "not interested" exits the lead (see {@link EngagementLeadOutcomeService}).
     * Anything else becomes an email REPLY task for a human, and the matching members are marked
     * handled so the engine sends nothing new while the reply waits.
     *
     * @return true if the email produced an action (note, exit or task)
     */
    public boolean handleEmailReply(String instituteId, String email, String subject, String text,
                                    String messageId) {
        return handleEmailReply(instituteId, email, subject, text, messageId, null, null);
    }

    /**
     * @param repliedToActionId the engine action that sent the email this answers, when known
     * @param mailbox           the institute address the reply came in to, when known
     */
    public boolean handleEmailReply(String instituteId, String email, String subject, String text,
                                    String messageId, String repliedToActionId, String mailbox) {
        return handleEmailReply(instituteId, email, subject, text, messageId, repliedToActionId, mailbox, false);
    }

    /**
     * @param autoSubmitted the email carried an auto-reply header (Auto-Submitted, X-Autoreply,
     *                      Precedence: auto_reply), as notification-service recorded it
     */
    public boolean handleEmailReply(String instituteId, String email, String subject, String text,
                                    String messageId, String repliedToActionId, String mailbox,
                                    boolean autoSubmitted) {
        if (messageId == null || messageId.isBlank() || replyMemberQueries == null) return false;
        String from = email != null ? email.trim().toLowerCase(Locale.ROOT) : "";
        if (from.isEmpty() || !from.contains("@")) return false;
        String topic = subject != null ? subject.replaceAll("(?i)^\\s*((re|fwd?|aw)\\s*:\\s*)+", "").trim() : "";
        String body = text != null && !text.isBlank() ? text.trim() : topic;
        if (body.isEmpty()) return false;
        // A bounce, an out-of-office, a helpdesk notice or a spam filter's challenge: nobody to answer,
        // and never an opt-out (a challenge says "spam" but no person asked anything).
        String automatedKind = EngagementAutomatedReply.automatedEmailKind(from, subject, body, autoSubmitted);
        if (automatedKind != null) {
            ignoreAutomatedEmail(instituteId, from, messageId, automatedKind, body, repliedToActionId, mailbox);
            return false;
        }

        // Before the member lookup: a booked meeting usually ended the person's membership.
        if (handledAsMeetingReply(instituteId, "EMAIL", null, from, body, replyKey(messageId))) return true;

        List<EngagementReplyMemberQueries.LiveMember> live = replyMemberQueries.findLiveMembersByEmail(instituteId, from);
        Instant now = Instant.now();
        if (live.isEmpty()) {
            // No engine holds them: a lead handed to a counsellor writes to that counsellor (O4).
            boolean stop = OPT_OUT.matcher(body).find() || (!topic.isEmpty() && OPT_OUT.matcher(topic).find());
            return !stop && forwardToCounsellor(instituteId, null, from, "EMAIL", body, replyKey(messageId), now);
        }
        if (memberRepository.claimHandledReply(instituteId, replyKey(messageId), now) == 0) return false;

        EngagementReplyMemberQueries.LiveMember target = emailReplyTarget(instituteId, live, repliedToActionId, mailbox);
        EngagementAction note = new EngagementAction();
        note.setInstituteId(instituteId);
        note.setKind("REPLY");
        note.setActionType("SEND_MESSAGE");
        note.setChannel("EMAIL");
        note.setStatus("OPEN");
        note.setScheduledFor(now);
        note.setExpiresAt(now.plus(Duration.ofHours(taskExpireHours)));

        String theirWords = OWN_UNSUBSCRIBE_LINE.matcher(body).replaceAll(" ");
        if (OPT_OUT.matcher(theirWords).find() || (!topic.isEmpty() && OPT_OUT.matcher(topic).find())) {
            int stopped = memberRepository.optOutMembers(live.stream().map(m -> m.getMemberId()).toList(), now);
            if (outcomeService != null) outcomeService.mirrorOptOut(instituteId, live, "EMAIL", body);
            note.setEngineId(target.getEngineId());
            note.setMemberId(target.getMemberId());
            note.setPriority(BigDecimal.valueOf(85));
            note.setRationale(cap("Asked by email to stop — opted out of " + stopped
                    + " engine membership(s) for this address. Their message: " + body));
            actionRepository.save(note);
            log.info("Opt-out email for member {}: {} membership(s) opted out", target.getMemberId(), stopped);
            return true;
        }

        if (NOT_INTERESTED_CLEAR.matcher(body).find() && outcomeService != null) {
            List<EngagementReplyMemberQueries.LiveMember> left =
                    outcomeService.exitNotInterested(instituteId, live, "EMAIL", body, now);
            if (!left.isEmpty()) {
                java.util.Set<String> gone = new java.util.HashSet<>();
                left.forEach(m -> gone.add(m.getMemberId()));
                live = live.stream().filter(m -> !gone.contains(m.getMemberId())).toList();
                if (live.isEmpty()) return true;
                target = emailReplyTarget(instituteId, live, repliedToActionId, mailbox);
            }
        }

        // Asking for a meeting: the engine books it on its booking page (or offers free slots).
        EngagementEngine askingEngine = meetingIntents == null ? null : engineRepository.findById(target.getEngineId()).orElse(null);
        if (askingEngine != null && bookedFromReply(askingEngine, target.getMemberId(), target.getUserId(),
                target.getAudienceResponseId(), "EMAIL", body)) {
            return true;
        }

        String label = STOP_MENTION.matcher(body).find() || NOT_INTERESTED_CLEAR.matcher(body).find() ? "stop-mention"
                : isCallRequest(body) ? "callback"
                : ESCALATE_TRIPWIRE.matcher(body).find() ? "money/complaint" : null;

        // D3 (2026-12-24): a person who wrote back ("please share your brochure", "contact me on my cell")
        // goes to a counsellor now, when the engine names a list for interested leads: the lead moves there,
        // that list's pool assigns it and the counsellor is alerted with these words. Until then such a
        // reply waited in the inbox as a task with no draft and expired after taskExpireHours. A stop
        // mention or a dispute (refund, complaint, legal) still goes to the inbox for whoever handles
        // those; a pricing question ("share your fees") is interest and goes to the counsellor.
        if (interestHandover != null && !"stop-mention".equals(label) && !MONEY_DISPUTE.matcher(body).find()) {
            EngagementEngine handingEngine = askingEngine != null ? askingEngine
                    : engineRepository.findById(target.getEngineId()).orElse(null);
            if (handingEngine != null && interestHandover.handOver(handingEngine, target.getMemberId(), "EMAIL",
                    "callback".equals(label) ? "They replied by email asking for a call" : "They replied by email",
                    body, true) != null) {
                for (EngagementReplyMemberQueries.LiveMember m : live) {
                    long cadence = m.getCadenceHours() != null ? Math.max(m.getCadenceHours(), 1) : 72;
                    memberRepository.markReplyHandled(m.getMemberId(), now, now.plus(Duration.ofHours(cadence)));
                }
                return true;
            }
        }
        // A second message while the first still waits for a person: inbox only, no second alert.
        boolean alreadyWaiting = actionRepository.countOpenRepliesSince(target.getMemberId(),
                now.minus(Duration.ofHours(REPLY_ALERT_QUIET_HOURS))) > 0;
        note.setEngineId(target.getEngineId());
        note.setMemberId(target.getMemberId());
        note.setPriority(BigDecimal.valueOf(label != null ? 85 : 75));
        note.setVariablesJson(emailAnswerVariables(topic, messageId, answeringSender(instituteId, target, mailbox)));
        note.setRationale(cap("Replied by email" + (label != null ? " (" + label + ")" : "")
                + ". Answer them by email; the engine sends nothing new until its next check. Their message: "
                + body));
        EngagementAction savedNote = actionRepository.save(note);
        for (EngagementReplyMemberQueries.LiveMember m : live) {
            long cadence = m.getCadenceHours() != null ? Math.max(m.getCadenceHours(), 1) : 72;
            memberRepository.markReplyHandled(m.getMemberId(), now, now.plus(Duration.ofHours(cadence)));
        }
        if (!alreadyWaiting || label != null) {
            alertReplyWaiting(target, savedNote != null ? savedNote : note,
                    "they replied by email" + (label != null ? " (" + label + ")" : ""), body);
        }
        return true;
    }

    /**
     * An out-of-office or a delivery notice: no task and no alert. The members are marked handled, or the
     * sweep would read the ledger's new email reply as someone waiting for an answer. A closed NO_OP row
     * on the person's engine history says what came in, so nobody wonders why it was not answered.
     */
    private void ignoreAutomatedEmail(String instituteId, String from, String messageId, String kind, String body,
                                      String repliedToActionId, String mailbox) {
        List<EngagementReplyMemberQueries.LiveMember> live = replyMemberQueries.findLiveMembersByEmail(instituteId, from);
        if (live.isEmpty()) return;
        Instant now = Instant.now();
        if (memberRepository.claimHandledReply(instituteId, replyKey(messageId), now) == 0) return;
        try {
            EngagementReplyMemberQueries.LiveMember target = emailReplyTarget(instituteId, live, repliedToActionId, mailbox);
            EngagementAction note = new EngagementAction();
            note.setEngineId(target.getEngineId());
            note.setMemberId(target.getMemberId());
            note.setInstituteId(instituteId);
            note.setKind("NO_OP");
            note.setStatus("DONE");
            note.setChannel("EMAIL");
            String said = body == null ? "" : body.replaceAll("\\s+", " ").trim();
            note.setRationale(cap("Automated email (" + kind + "), not a reply from the person: no task, nothing "
                    + "sent, the engine carries on. It said: " + (said.length() > 300 ? said.substring(0, 300) + "…" : said)));
            actionRepository.save(note);
        } catch (RuntimeException e) {
            log.warn("Automated email note not saved in institute {}: {}", instituteId, e.getMessage());
        }
        for (EngagementReplyMemberQueries.LiveMember m : live) {
            long cadence = m.getCadenceHours() != null ? Math.max(m.getCadenceHours(), 1) : 72;
            memberRepository.markReplyHandled(m.getMemberId(), now, now.plus(Duration.ofHours(cadence)));
        }
        log.info("Automated email ({}) ignored for {} member(s) in institute {}", kind, live.size(), instituteId);
    }

    /** The handled-reply key of a message: Message-IDs can outgrow the 255-char key column. */
    private boolean handledAsMeetingReply(String instituteId, String channel, String phone10, String email,
                                          String text, String dedupKey) {
        if (meetingIntents == null) return false;
        // A request to stop wins over everything, a meeting included: the opt-out path handles it.
        if (OPT_OUT.matcher(text).find()) return false;
        try {
            return meetingIntents.handle(instituteId, channel, phone10, email, text, dedupKey);
        } catch (RuntimeException e) {
            // Never lose the reply: the normal handling below still sees it.
            log.warn("Meeting reply handling failed in institute {}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    private boolean bookedFromReply(EngagementEngine engine, String memberId, String userId, String responseId,
                                    String channel, String text) {
        try {
            return meetingIntents.bookFromReply(engine, memberId, userId, responseId, channel, text);
        } catch (RuntimeException e) {
            log.warn("Booking from a {} reply failed for member {}: {}", channel, memberId, e.getMessage());
            return false;
        }
    }

    static String replyKey(String messageId) {
        if (messageId.length() <= 255) return messageId;
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(messageId.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "sha256:" + java.util.HexFormat.of().formatHex(h);
        } catch (java.security.NoSuchAlgorithmException e) {
            return messageId.substring(0, 255);
        }
    }

    /**
     * Which engine an email answers: the one that sent the email it replies to, else the one sending
     * from the mailbox it came in to. One person can be in several engines, and each sends from its
     * own address: the most recently decided one may never have written to them.
     */
    private EngagementReplyMemberQueries.LiveMember emailReplyTarget(
            String instituteId, List<EngagementReplyMemberQueries.LiveMember> live,
            String repliedToActionId, String mailbox) {
        if (repliedToActionId != null && !repliedToActionId.isBlank()) {
            String engineId = actionRepository.findById(repliedToActionId)
                    .filter(a -> instituteId.equals(a.getInstituteId()))
                    .map(EngagementAction::getEngineId)
                    .orElse(null);
            for (EngagementReplyMemberQueries.LiveMember m : live) {
                if (m.getEngineId().equals(engineId)) return m;
            }
        }
        String mailboxSender = verifiedSenderOf(instituteId, mailbox, null);
        if (mailboxSender != null) {
            for (EngagementReplyMemberQueries.LiveMember m : live) {
                if (mailboxSender.equals(emailTypeOfEngine(m.getEngineId()))) return m;
            }
        }
        return live.get(0);
    }

    /**
     * The sender node to answer from when it is not the engine's own: the engine may send from another
     * address now, or the reply may have matched no engine by address. Null means use the engine's sender.
     */
    private String answeringSender(String instituteId, EngagementReplyMemberQueries.LiveMember target, String mailbox) {
        String own = emailTypeOfEngine(target.getEngineId());
        String sender = verifiedSenderOf(instituteId, mailbox, own);
        return sender == null || sender.equals(own) ? null : sender;
    }

    /** The verified sender node with this address, the preferred one if it has it; null when there is none. */
    private String verifiedSenderOf(String instituteId, String mailbox, String preferred) {
        if (channelReadiness == null || mailbox == null || mailbox.isBlank()) return null;
        try {
            String first = null;
            for (EngagementChannelReadiness.EmailSender s : channelReadiness.emailSenders(instituteId)) {
                if (!s.verified() || s.email() == null || !mailbox.trim().equalsIgnoreCase(s.email().trim())) continue;
                if (s.type().equals(preferred)) return preferred;
                if (first == null) first = s.type();
            }
            return first;
        } catch (Exception e) {
            log.warn("Could not read the email senders of institute {}: {}", instituteId, e.getMessage());
            return null;
        }
    }

    private String emailTypeOfEngine(String engineId) {
        return engineRepository.findById(engineId).map(engine -> {
            try {
                String type = JSON.readTree(engine.getChannels() == null ? "{}" : engine.getChannels())
                        .path("EMAIL").path("emailType").asText("");
                return type.isBlank() ? EngagementDispatcher.DEFAULT_EMAIL_TYPE : type;
            } catch (Exception e) {
                return null;
            }
        }).orElse(null);
    }

    private static String emailAnswerVariables(String topic, String messageId, String answeringSender) {
        java.util.Map<String, String> vars = new java.util.HashMap<>();
        vars.put(EngagementDispatcher.VAR_SUBJECT, topic.isEmpty() ? "Re: your message" : "Re: " + topic);
        vars.put(EngagementDispatcher.VAR_IN_REPLY_TO, messageId);
        if (answeringSender != null) vars.put(EngagementDispatcher.VAR_REPLY_EMAIL_TYPE, answeringSender);
        try {
            return JSON.writeValueAsString(vars);
        } catch (Exception e) {
            return null;
        }
    }

    private List<EngagementReplyMemberQueries.LiveMember> liveByPhone(String instituteId, String phone10) {
        if (replyMemberQueries == null) return List.of();
        try {
            return replyMemberQueries.findLiveMembersByPhone(instituteId, phone10);
        } catch (Exception e) {
            log.warn("Live member lookup failed for a reply in institute {}: {}", instituteId, e.getMessage());
            return List.of();
        }
    }

    private void createEscalationTask(EngagementEngine engine,
                                      EngagementMemberRepository.AutoReplyCandidate cand,
                                      EngagementPromptVersion prompt, String suggestedReply,
                                      Instant now, String label, String reason) {
        EngagementAction task = new EngagementAction();
        task.setEngineId(engine.getId());
        task.setMemberId(cand.getMemberId());
        task.setInstituteId(engine.getInstituteId());
        task.setPromptVersionId(prompt != null ? prompt.getId() : null);
        task.setKind("REPLY");
        task.setActionType("SEND_MESSAGE");
        task.setChannel("WHATSAPP");
        task.setStatus("OPEN");
        task.setDraftBody(cap(suggestedReply));
        task.setRationale(cap("Escalated (" + label + "): " + reason));
        task.setPriority(BigDecimal.valueOf(85));
        task.setScheduledFor(now);
        task.setExpiresAt(now.plus(Duration.ofHours(taskExpireHours)));
        task = actionRepository.save(task);
        if (teamAlertService != null) {
            var alertMember = memberRepository.findById(cand.getMemberId()).orElse(null);
            if (alertMember != null) teamAlertService.notifyEscalated(engine, alertMember, task, reason, null);
        }
    }

    /** Non-null reason = force ESCALATE despite an ANSWER verdict. Deterministic, no LLM involved. */
    private String escalationOverride(String inbound, String draftedReply, String brief) {
        // Legacy truncated previews (100 chars + "..."): never auto-answer a partially-read message.
        if (inbound.length() >= 100 && inbound.endsWith("...")) {
            return "Reply text appears truncated — a human should read the full message.";
        }
        if (STOP_MENTION.matcher(inbound).find() || NOT_INTERESTED_CLEAR.matcher(inbound).find()) {
            return "Reply may be asking to stop or saying they are not interested — human review required.";
        }
        if (isCallRequest(inbound)) {
            return "Reply asks for a call back — a person should schedule the call.";
        }
        if (ESCALATE_TRIPWIRE.matcher(inbound).find()) {
            return "Reply mentions money/anger/legal terms — human review required.";
        }
        if (draftedReply != null && ESCALATE_TRIPWIRE.matcher(draftedReply).find()) {
            return "Drafted answer touches money/anger/legal terms — human review required.";
        }
        if (draftedReply != null) {
            // Any link in the auto-send must literally appear in the engine's brief — an invented or
            // injected URL never goes out autonomously.
            Matcher m = URL_IN_REPLY.matcher(draftedReply);
            String briefLower = brief != null ? brief.toLowerCase(Locale.ROOT) : "";
            while (m.find()) {
                // Strip trailing punctuation AND WhatsApp/markdown formatting chars (*_~'">) so a
                // brief link the model wrapped in bold ("*https://…*") doesn't false-trip.
                String url = m.group().replaceAll("[)\\].,;:!?*_~'\">]+$", "");
                if (!briefLower.contains(url.toLowerCase(Locale.ROOT))) {
                    return "Drafted answer contains a link not present in the engine's brief.";
                }
            }
        }
        return null;
    }

    private static String last10(String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("[^0-9]", "");
        if (d.isEmpty()) return null;
        return d.length() <= 10 ? d : d.substring(d.length() - 10);
    }

    private static String cap(String s) {
        if (s == null) return null;
        return s.length() <= MAX_DRAFT_CHARS ? s : s.substring(0, MAX_DRAFT_CHARS);
    }

    /**
     * Q7: the language this reply is written in, stored on the member (memory_json.lang) so the engine's
     * next proactive message and template use it too. An unclear reply ("ok") keeps the one seen before.
     */
    String rememberLanguage(String memberId, String replyText, Instant now) {
        String detected = LeadLanguage.detect(replyText);
        try {
            if (detected != null) {
                memberRepository.setMemoryFact(memberId, "{lang}", "\"" + detected + "\"", now);
                return detected;
            }
            EngagementMember m = memberRepository.findById(memberId).orElse(null);
            return m == null ? null : EngagementDecisionService.rememberedLanguage(m);
        } catch (Exception e) {
            log.debug("Could not remember the language of member {}: {}", memberId, e.getMessage());
            return detected;
        }
    }
}
