package vacademy.io.admin_core_service.features.engagement.service;

import vacademy.io.admin_core_service.features.notification.util.PhoneCountryUtil;
import vacademy.io.common.institute.entity.Institute;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.engagement.client.EngagementInternalClients;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementAction;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.templates.EngagementEmailTemplateCatalog;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendResponse;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.engagement.spi.Subject;
import vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The send path for the copilot inbox (Phase 1b). A human reviews a draft and hits send;
 * this dispatches it exactly once and stamps the correlation key so Phase 0's ledger can
 * later say "did this exact decision land / get read?".
 *
 * AT-MOST-ONCE (design §6.3): the caller claims the action (OPEN/ACKED → DISPATCHING) BEFORE
 * this runs; the send stamps options.sourceId = action.id → notification_log.correlation_id.
 * There is no dedup at UnifiedSendService, so the claim is the only guard against a double
 * send from two admins clicking at once — never move it after the send.
 *
 * Channel reality (fact §1.7): WhatsApp needs a Meta-approved template + variables, so a
 * WhatsApp send with no template_name is REJECTED here (the template-negotiation flow is a
 * later sub-phase). Email and in-app are free-form and send the draft directly.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class EngagementDispatcher {

    public static final String SOURCE = "ENGAGEMENT_ENGINE";

    /**
     * variables_json key AiCallActionService stamps with the number the call was on, so an
     * AI-call promise ("shall I send it on this WhatsApp number?") goes to that number even when
     * the lead row and the student row hold none — 44 of the first 106 promises had no phone
     * ContactResolver could find. Trusted ONLY on source=AI_CALL rows: a brain-drafted row's
     * variables come from the model, and a model-written "_toPhone" must never redirect a send.
     * Always stripped before the variables go to Meta.
     */
    public static final String VAR_TO_PHONE = "_toPhone";
    /**
     * variables_json key AiCallActionService stamps with the channel id of the WhatsApp number the
     * rule sends from. Trusted, like {@link #VAR_TO_PHONE}, only on source=AI_CALL rows. Always stripped.
     */
    public static final String VAR_WHATSAPP_SENDER = "_whatsappSender";

    /** variables_json key for an EMAIL action's subject line (the brain writes it). */
    public static final String VAR_SUBJECT = "_subject";
    /** variables_json key on a REPLY: comma-separated assets asset ids to send with the text. */
    public static final String VAR_ASSET_IDS = "_assetIds";
    /** B6: the approved email template version a template-only email was drafted on (A3 catalog). */
    public static final String VAR_EMAIL_TEMPLATE = "_emailTemplateId";
    /** The admin's time-boxed update this message shares: once it ends, this must not go out. */
    public static final String VAR_UPDATE_ID = "_updateId";
    /** R7: a first-touch acknowledgement of a fresh enquiry, allowed in the evening grace window. */
    public static final String VAR_ACKNOWLEDGEMENT = "_ack";
    /** An email answer: the sender node of the address the person wrote to, when not the engine's own. */
    public static final String VAR_REPLY_EMAIL_TYPE = "_replyEmailType";
    /** An email answer: the Message-ID of the person's email, so ours joins their thread. */
    public static final String VAR_IN_REPLY_TO = "_inReplyTo";

    /** The sender every engine email used before channels.EMAIL.emailType existed. */
    static final String DEFAULT_EMAIL_TYPE = "UTILITY_EMAIL";

    private final NotificationService notificationService;
    private final EngagementActionRepository actionRepository;
    private final EngagementMemberRepository memberRepository;
    private final TimelineEventService timelineEventService;
    private final ContactResolver contactResolver;
    private final EngagementInternalClients clients;
    private final EngagementEngineRepository engineRepository;
    private final PolicyGate policyGate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** The institute's country, for the country code of a number typed without one (P10); optional. */
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.institute.repository.InstituteRepository instituteRepository;

    /** AI-calling queue + the engine's agent pool; optional so a context without them still starts. */
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.telephony.queue.AiCallQueueService aiCallQueue;

    @Autowired(required = false)
    private EngagementAiCallPool aiCallPool;

    /** The engine's assets, for the attachments of a REPLY; optional so a context without it still starts. */
    @Autowired(required = false)
    private EngagementAssetService assetService;

    /** Time-boxed updates and offers; optional so a context without it still starts. */
    @Autowired(required = false)
    private EngagementUpdateService updateService;

    /** The templates track's renderer (A3); optional so a context without it still starts. */
    @Autowired(required = false)
    private EngagementEmailTemplateCatalog emailCatalog;

    /** The engine's approved WhatsApp templates (Q8); optional so a context without it still starts. */
    @Autowired(required = false)
    private vacademy.io.admin_core_service.features.engagement.repository.EngagementTemplateProposalRepository templateRepository;

    /** The bounce blocklist; optional so a context without it still starts. */
    @Autowired(required = false)
    private EngagementEmailSuppression emailSuppression;

    /**
     * Dispatch an action that has ALREADY been claimed (status DISPATCHING). {@code editedBody}
     * (nullable) is the human's edit — recorded as sent_body so an EDITED-vs-ACCEPTED label is
     * derivable. Settles the action to SENT / FAILED and, on success, writes a REACHOUT timeline
     * event so a counsellor sees the engine already reached out.
     */
    /** Pre-send rejection (no message left the building) → safe to return the task to OPEN. */
    private static class SendRejectedException extends RuntimeException {
        SendRejectedException(String m) { super(m); }
    }

    /**
     * Q6: the provider said "not now" (throttled, the sender's daily cap, no credits): nothing went out
     * and the same message may go later. An automatic send is rescheduled, not failed for good.
     */
    static final class SendLaterException extends RuntimeException {
        final Instant retryAt;
        SendLaterException(String m, Instant retryAt) { super(m); this.retryAt = retryAt; }
    }

    /**
     * Q6/Q8: this message can never go as it is: the person unsubscribed or opted out of the channel, the
     * address is blocked, or its WhatsApp template was paused or retired. Nothing went out; the engine
     * looks again and picks another message or channel. {@code channel} is set when the channel itself
     * cannot reach this person.
     */
    static final class NotReachableException extends RuntimeException {
        final String channel;
        NotReachableException(String m, String channel) { super(m); this.channel = channel; }
    }

    /** Q6: how long a throttled send waits, and one held by a daily cap or missing credits. */
    static final Duration THROTTLE_RETRY = Duration.ofMinutes(30);
    static final Duration CAP_RETRY = Duration.ofHours(6);

    public EngagementAction dispatchClaimed(EngagementAction action, String editedBody, String actorId) {
        return dispatchClaimed(action, editedBody, actorId, false);
    }

    /**
     * @param answeringTheirMessage true only for an answer to a message the person just sent us about a
     *        meeting they hold: a member who EXITED because the goal was met (meeting booked) may still be
     *        answered, but an opted-out one never. Everything else keeps the strict consent check.
     */
    public EngagementAction dispatchClaimed(EngagementAction action, String editedBody, String actorId,
                                            boolean answeringTheirMessage) {
        String channel = action.getChannel() != null ? action.getChannel().toUpperCase() : "";
        try {
            if (EngagementActionTypes.isCrmAction(action.getActionType())) {
                throw new SendRejectedException("This is a CRM action, not a message: approve it instead of sending it.");
            }
            // Resolve INSIDE the try: a DB blip here would otherwise leave the row stuck in
            // DISPATCHING forever (no reaper reaches it) — the worst failure class. On failure
            // it now settles to FAILED, which is visible and reopenable.
            EngagementMember member = memberRepository.findById(action.getMemberId())
                    .orElseThrow(() -> new IllegalStateException("member missing for action " + action.getId()));
            // Consent holds for every send, a human's send-on-behalf included: a task drafted before
            // the person opted out (or left the audience) must not reach them afterwards.
            if ("OPTED_OUT".equals(member.getStatus())
                    || ("EXITED".equals(member.getStatus()) && !answeringTheirMessage)) {
                throw new SendRejectedException("This person has opted out or left the audience, so nothing was sent.");
            }
            // The member row only learns of a CRM opt-out at the next decision, so a task drafted for
            // a lead must re-read the lead row before a human sends it (F2 / L3). An AI-call promise
            // stops only on an opt-out, as in the dispatch job. A lead marked Converted or Lost stops
            // the engine's own sends, not a human who chooses to send this draft.
            PolicyGate.LeadBlock leadBlock = policyGate.leadBlock(action.getInstituteId(), member.getAudienceResponseId());
            if (!PolicyGate.isLeadOutcome(leadBlock)
                    && EngagementDispatchJob.leadNotSendableReason(leadBlock, action) != null) {
                throw new SendRejectedException(
                        "This lead has opted out or was removed in the CRM, so nothing was sent.");
            }
            // Approved or scheduled before the offer ended: too late now, whoever presses send.
            String updateId = parseVariables(action.getVariablesJson()).get(VAR_UPDATE_ID);
            if (updateId != null && updateService != null && !updateService.isLive(updateId, Instant.now())) {
                throw new SendRejectedException("This offer or update has ended, so nothing was sent.");
            }
            Subject subject = contactResolver.resolve(List.of(member)).get(0);

            // Resolve the SENT body per channel. A PROACTIVE WhatsApp (kind!=REPLY) is a FIXED
            // Meta-approved template render (draftBody at decision time); free text can't change what
            // Meta sends, so a body edit is REJECTED rather than silently dropped (which would falsify
            // sent_body/outcome). A WhatsApp REPLY (kind=REPLY) is a free-form session message, so its
            // body IS editable — like EMAIL/IN_APP, the human's edit is the sent content.
            boolean fixedTemplate = ("WHATSAPP".equals(channel) && !"REPLY".equalsIgnoreCase(action.getKind()))
                    || ("EMAIL".equals(channel) && parseVariables(action.getVariablesJson()).containsKey(VAR_EMAIL_TEMPLATE));
            String body;
            if (fixedTemplate) {
                if (editedBody != null && !editedBody.isBlank() && !editedBody.equals(action.getDraftBody())) {
                    throw new SendRejectedException("EMAIL".equals(channel)
                            ? "This email uses an approved template — its text can't be edited here."
                            : "WhatsApp uses a fixed Meta-approved template — its text can't be edited; "
                            + "change the variables instead.");
                }
                body = action.getDraftBody();
                action.setSentBody(body);
                action.setOutcome("ACCEPTED");
            } else {
                body = editedBody != null && !editedBody.isBlank() ? editedBody : action.getDraftBody();
                action.setSentBody(body);
                // Label from the ACTUALLY SENT body vs the draft — a blank editedBody falls back to the
                // draft, so it reads ACCEPTED, not EDITED (else autotune labels rot).
                action.setOutcome(body != null && !body.equals(action.getDraftBody()) ? "EDITED" : "ACCEPTED");
            }

            switch (channel) {
                case "EMAIL" -> sendEmail(action, subject, body);
                case "IN_APP" -> sendInApp(action, subject, body);
                case "WHATSAPP" -> sendWhatsApp(action, subject, body);
                case "AI_CALL" -> sendAiCall(action, member, subject);
                default -> throw new SendRejectedException("Unsupported channel for send: " + channel);
            }
            action.setStatus("SENT");
            action.setDispatchedAt(Instant.now());
            action.setCompletedAt(Instant.now());
            writeReachoutTimeline(action, member, subject, body, actorId);
        } catch (SendLaterException later) {
            // Q6: not sent, and it may go later. An automatic send waits for its retry time; a person
            // pressing send is told, and the draft stays theirs.
            action.setErrorMessage(cap(later.getMessage()));
            if ("SEND".equalsIgnoreCase(action.getKind())) {
                // Never past its own expiry: a message written for that day must not go out days later, and
                // while it waits no new decision is made for the person. Past it, the engine decides afresh.
                if (action.getExpiresAt() != null && !later.retryAt.isBefore(action.getExpiresAt())) {
                    action.setStatus("EXPIRED");
                    EngagementAction saved = actionRepository.save(action);
                    wakeAfterNotSent(action.getMemberId(), Instant.now());
                    return saved;
                }
                action.setStatus("OPEN");
                action.setScheduledFor(later.retryAt);
                return actionRepository.save(action);
            }
            action.setStatus("OPEN");
            actionRepository.save(action);
            throw new VacademyException(later.getMessage());
        } catch (NotReachableException gone) {
            // Q6/Q8: this message can never go as it is. Remember a channel that cannot reach them, so the
            // engine stops choosing it, and have the engine look again now for another message.
            Instant now = Instant.now();
            if (gone.channel != null) markUnreachable(action.getMemberId(), gone.channel, gone.getMessage(), now);
            if ("SEND".equalsIgnoreCase(action.getKind())) {
                action.setStatus("EXPIRED");
                action.setErrorMessage(cap(gone.getMessage()));
                EngagementAction saved = actionRepository.save(action);
                wakeAfterNotSent(action.getMemberId(), now);
                return saved;
            }
            action.setStatus("OPEN");
            action.setErrorMessage(cap(gone.getMessage()));
            actionRepository.save(action);
            throw new VacademyException(gone.getMessage());
        } catch (SendRejectedException re) {
            // Nothing was sent (pre-send guard). Return to OPEN so the human can re-handle.
            action.setStatus("OPEN");
            action.setErrorMessage(re.getMessage());
            actionRepository.save(action);
            throw new VacademyException(re.getMessage());
        } catch (Exception e) {
            // ANY error once we may have hit the sender is UNKNOWN-outcome, NOT open: the POST may
            // have landed even if the response was lost/garbled (a 2xx empty body throws inside
            // sendUnified AFTER delivery). Marking OPEN here would let a human re-send → duplicate.
            // FAILED blocks the re-send CAS; correlation_id lets a later reconcile confirm delivery.
            log.error("Dispatch failed (unknown outcome) for action {}: {}", action.getId(), e.getMessage(), e);
            action.setStatus("FAILED");
            action.setErrorMessage(e.getMessage());
            action.setDispatchedAt(Instant.now());
        }
        return actionRepository.save(action);
    }

    /**
     * Queue an AI voice call for the person with the next agent in the engine's pool. The call
     * itself goes out through the AI-calling queue (calling hours, credits, daily cap and the
     * already-assigned-lead guard all still apply), so SENT here means "handed to the queue"; what
     * the call achieves comes back through the ai_calls data point.
     */
    private void sendAiCall(EngagementAction action, EngagementMember member, Subject subject) {
        if (aiCallQueue == null || aiCallPool == null) {
            throw new SendRejectedException("AI calling is unavailable right now.");
        }
        if (subject.getPhone() == null || subject.getPhone().isBlank()) {
            throw new SendRejectedException("No phone number on file for this person");
        }
        EngagementEngine engine = engineRepository.findById(action.getEngineId())
                .orElseThrow(() -> new SendRejectedException("The engine no longer exists."));
        String agentId = aiCallPool.next(engine);
        if (agentId == null) {
            throw new SendRejectedException("This engine has no AI agent to call with. Add one to its AI call pool.");
        }
        var req = new vacademy.io.admin_core_service.features.telephony.core.dto.AiCallRequestDTO();
        req.setInstituteId(action.getInstituteId());
        req.setUserId(subject.getUserId());
        req.setPhoneNumber(subject.getPhone());
        req.setResponseId(member.getAudienceResponseId());
        req.setCustomerName(subject.getName());
        req.setCampaignId(agentId);   // an agent's id IS its campaign id in AI_CALLING_SETTING
        req.setMetadata(Map.of("engagement_engine_id", action.getEngineId(),
                "engagement_action_id", action.getId()));
        var result = aiCallQueue.enqueue(req,
                vacademy.io.admin_core_service.features.telephony.enums.CallTrigger.AUTOMATION,
                "ENGAGEMENT_ENGINE", action.getId(), null);
        if (result != null && !result.isQueued()) {
            throw new SendRejectedException(result.getMessage() != null ? result.getMessage()
                    : "The call could not be queued.");
        }
        action.setVariablesJson(mergeVariable(action.getVariablesJson(), "_agentId", agentId));
    }

    private String mergeVariable(String json, String key, String value) {
        Map<String, String> vars = new java.util.LinkedHashMap<>(parseVariables(json));
        vars.put(key, value);
        try {
            return objectMapper.writeValueAsString(vars);
        } catch (Exception e) {
            return json;
        }
    }

    private void sendEmail(EngagementAction action, Subject subject, String body) {
        if (subject.getEmail() == null || subject.getEmail().isBlank()) {
            throw new SendRejectedException("No email address on file for this person");
        }
        if (emailSuppression != null && emailSuppression.isBlocked(subject.getEmail())) {
            throw new SendRejectedException(EngagementEmailSuppression.BOUNCED_REASON);
        }
        Map<String, String> vars = parseVariables(action.getVariablesJson());
        String subjectLine = vars.get(VAR_SUBJECT);
        String html = toHtml(body);
        // F4: the documents the reply AI chose for an email answer go in as links under the text.
        if ("REPLY".equalsIgnoreCase(action.getKind()) && vars.containsKey(VAR_ASSET_IDS)) {
            html = html + assetLinksHtml(assetsFor(action));
        }
        String templateId = vars.get(VAR_EMAIL_TEMPLATE);
        if (templateId != null) {
            // Template-only email (B6): render the exact approved version it was drafted on, and
            // refuse to send when a variable is missing or the template now breaks the brief (E2, E7).
            if (emailCatalog == null) throw new SendRejectedException("Email templates are unavailable right now.");
            Map<String, String> templateVars = new java.util.HashMap<>(vars);
            templateVars.remove(VAR_SUBJECT);
            templateVars.remove(VAR_EMAIL_TEMPLATE);
            var rendered = emailCatalog.renderById(templateId, action.getInstituteId(), templateVars)
                    .orElseThrow(() -> new SendRejectedException("The email template is no longer approved."));
            if (!rendered.sendable()) {
                throw new SendRejectedException("The email template can't be sent: "
                        + String.join("; ", concat(rendered.missingVariables(), rendered.problems())));
            }
            subjectLine = rendered.subject();
            html = rendered.html();
        }
        UnifiedSendRequest req = UnifiedSendRequest.builder()
                .instituteId(action.getInstituteId())
                .channel("EMAIL")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder()
                        .email(subject.getEmail())
                        .userId(subject.getUserId())
                        .name(subject.getName())
                        .build()))
                .options(UnifiedSendRequest.SendOptions.builder()
                        .emailSubject(subjectLine != null && !subjectLine.isBlank() ? subjectLine : deriveSubject(body))
                        .emailBody(html)  // the draft is plain text (or the template's own HTML)
                        .emailType(emailTypeFor(action))
                        .inReplyTo(vars.get(VAR_IN_REPLY_TO))
                        .source(SOURCE)          // → notification_log.source
                        .sourceId(action.getId()) // → correlation_id (Phase 0)
                        .build())
                .build();
        requireAccepted(notificationService.sendUnified(req), "email");
    }

    /**
     * In-app goes through the ANNOUNCEMENT chain (createSystemAlertAnnouncement), not a raw FCM
     * push: that persists a recipient_messages row the learner's in-app centre reads and a
     * message_interactions READ receipt — a bare SYSTEM_ALERT unified-send only fires a transient
     * push, writes nothing, swallows token errors, and would report a false SENT. In-app read state
     * lives in message_interactions (its own receipt), not notification_log.correlation_id, which
     * the ledger's observable flags already reflect.
     */
    private void sendInApp(EngagementAction action, Subject subject, String body) {
        if (subject.getUserId() == null) {
            throw new SendRejectedException("In-app messages need a platform account; this person has none");
        }
        notificationService.createSystemAlertAnnouncement(
                action.getInstituteId(), List.of(subject.getUserId()),
                "A message for you", body,
                "ENGAGEMENT_ENGINE", "Engagement Engine", "ADMIN", null);
        // createSystemAlertAnnouncement is void + best-effort-durable; it returns after persisting
        // the announcement. A hard failure throws (→ FAILED); otherwise the row is queryable.
    }

    /**
     * P10: WhatsApp needs the full international number. Forms, imports, "Add lead" and Google lead
     * forms store it as typed: "098765 43210", "9876543210". Like the workflow WhatsApp node, a bare
     * 10-digit number gets India's 91 when the institute is in India or has no country, and there an
     * 11-digit number with the trunk 0 loses the 0 first. Elsewhere the number is left as typed (an
     * Australian 0412 345 678 is not guessed at). A number typed with + or 00 is already international.
     * Under 10 digits it is not a mobile number at all.
     */
    String whatsAppNumber(String instituteId, String raw) {
        if (raw == null) throw new SendRejectedException("No phone number on file for this person");
        String trimmed = raw.trim();
        String digits = trimmed.replaceAll("[^0-9]", "");
        boolean international = trimmed.startsWith("+") || trimmed.startsWith("00");
        if (trimmed.startsWith("00")) digits = digits.substring(2);
        if (digits.length() < 10) {
            throw new SendRejectedException("This person's phone number (" + raw + ") is too short to be on WhatsApp");
        }
        if (international) return digits;
        boolean india = true;
        if (instituteRepository != null && instituteId != null) {
            try {
                india = PhoneCountryUtil.defaultsToIndia(
                        instituteRepository.findById(instituteId).map(Institute::getCountry).orElse(null));
            } catch (RuntimeException e) {
                log.debug("Institute {} country not read: {}", instituteId, e.getMessage());
            }
        }
        if (india && digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        return PhoneCountryUtil.normalizePhone(digits, india);
    }

    private void sendWhatsApp(EngagementAction action, Subject subject, String body) {
        Map<String, String> variables = new java.util.HashMap<>(parseVariables(action.getVariablesJson()));
        String calledNumber = variables.remove(VAR_TO_PHONE);
        // Taken off the variables: it chooses the number, it is not a template value.
        String whatsappSender = variables.remove(VAR_WHATSAPP_SENDER);
        if (!EngagementAction.SOURCE_AI_CALL.equals(action.getSource())) whatsappSender = null;
        String phone = EngagementAction.SOURCE_AI_CALL.equals(action.getSource())
                && calledNumber != null && !calledNumber.isBlank()
                ? calledNumber : subject.getPhone();
        if (phone == null || phone.isBlank()) {
            throw new SendRejectedException("No phone number on file for this person");
        }
        phone = whatsAppNumber(action.getInstituteId(), phone);
        // A REPLY is a free-form WhatsApp SESSION message (they messaged us first), NOT a template.
        // It is legal only inside Meta's 24h window, so verify the window is still open before sending
        // — a human answering an escalated reply hours later could otherwise send into a closed window
        // (Meta rejects free-form there). The auto-reply path checks the window too, but a human send
        // can lag, so this guard is the real gate.
        if ("REPLY".equalsIgnoreCase(action.getKind())) {
            sendWhatsAppReply(action, subject, body);
            return;
        }
        if (action.getTemplateName() == null || action.getTemplateName().isBlank()) {
            // The honest constraint: proactive WhatsApp is a pre-approved template + variables,
            // never free-form. Until the template-negotiation flow assigns an approved template,
            // this draft can only be sent on another channel or handled manually.
            throw new SendRejectedException(
                    "WhatsApp needs a Meta-approved template. Send this on email/in-app, or wait for "
                    + "template approval. (The AI draft is a preview of intent, not a sendable WhatsApp message.)");
        }
        // Q8: Meta paused or disabled the template, or a person retired it, after this was drafted. Sent
        // anyway it fails at Meta (and repeated failures hurt the number's quality).
        if (!templateStillApproved(action)) {
            throw new NotReachableException("Not sent: the WhatsApp template '" + action.getTemplateName()
                    + "' was paused or retired after this was drafted. The engine drafts another message.", null);
        }
        // A media header is only rendered as an IMAGE if headerType is literally "image".
        // WhatsAppService.buildHeaderConfig decides with
        //     "image".equalsIgnoreCase(headerType) ? "image" : "document"
        // so a null type silently becomes a document — and attaches filename "file.pdf".
        // Meta then compares that against the template's declared header and rejects the
        // whole send: "(#132012) header: Format mismatch, expected IMAGE, received
        // DOCUMENT". The URL was travelling correctly; only its type was missing.
        // Carried per-action in variables_json rather than as a column: it belongs to the
        // template the rule chose, and "_"-prefixed keys are filtered out of the body
        // parameters by both provider paths, so it cannot disturb the positional count.
        String headerType = variables.get("_headerType");
        UnifiedSendRequest req = UnifiedSendRequest.builder()
                .instituteId(action.getInstituteId())
                .channel("WHATSAPP")
                .templateName(action.getTemplateName())
                // Meta identifies a template by name+language; use the locale it was registered under
                // (stamped when the template was attached), not a hardcoded "en" that fails for hi.
                .languageCode(action.getTemplateLanguage() != null && !action.getTemplateLanguage().isBlank()
                        ? action.getTemplateLanguage() : "en")
                .recipients(List.of(UnifiedSendRequest.Recipient.builder()
                        .phone(phone)
                        .userId(subject.getUserId())
                        .name(subject.getName())
                        .variables(variables)
                        .build()))
                .options(UnifiedSendRequest.SendOptions.builder()
                        .source(SOURCE)
                        .sourceId(action.getId())
                        // Null for a text-header or headerless template, which is what
                        // UnifiedSendService expects when there is no media to attach.
                        .headerType(headerType != null && !headerType.isBlank() ? headerType : null)
                        .whatsappSender(whatsappSender != null && !whatsappSender.isBlank()
                                ? whatsappSender.trim() : null)
                        .build())
                .build();
        requireAccepted(notificationService.sendUnified(req), "whatsapp");
    }

    /**
     * Free-form WhatsApp session reply (kind=REPLY). Legal ONLY inside Meta's 24h window, so the
     * window is verified here — a human answering an escalated reply can lag hours past the window,
     * and a free-form send there is rejected by Meta. The correlation key is the action id, so the
     * ledger attributes it exactly like a template send.
     */
    private void sendWhatsAppReply(EngagementAction action, Subject subject, String body) {
        if (body == null || body.isBlank()) {
            throw new SendRejectedException("Empty reply — nothing to send");
        }
        // Assets: a link rides inside the text, a file goes out as its own attachment after it.
        java.util.List<vacademy.io.admin_core_service.features.engagement.entity.EngagementAsset> assets =
                assetsFor(action);
        StringBuilder text = new StringBuilder(body);
        for (var a : assets) {
            if ("link".equals(a.getMediaType())) text.append("\n\n").append(a.getTitle()).append(": ").append(a.getUrl());
        }
        String message = text.toString();
        // Pre-send local validation mirroring notification_service's 400 guard: reject HERE so the
        // task returns to OPEN (fixable) instead of the remote 400 collapsing into a generic error
        // → FAILED (which hides a never-sent, human-editable reply from the default inbox).
        if (message.length() > 4096) {
            throw new SendRejectedException(
                    "WhatsApp messages are capped at 4096 characters — shorten the reply and send again.");
        }
        Instant windowOpen = memberRepository.findById(action.getMemberId())
                .map(EngagementMember::getWindowOpenUntil).orElse(null);
        if (windowOpen == null || windowOpen.isBefore(Instant.now())) {
            throw new SendRejectedException(
                    "The 24h WhatsApp reply window has closed — reach this person with an approved "
                    + "template instead.");
        }
        // Any failure here propagates to the caller's generic catch → FAILED (unknown outcome: the
        // POST may have landed), never OPEN — same at-most-once discipline as the template path.
        // Success = the explicit accepted flag, NOT a non-blank wamid: WATI's session API returns no
        // per-message id after a real delivery, and keying on wamid would fail every WATI reply.
        JsonNode resp = clients.sendWhatsAppReply(action.getInstituteId(),
                whatsAppNumber(action.getInstituteId(), subject.getPhone()), message, action.getId());
        if (resp == null || !resp.path("accepted").asBoolean(false)) {
            throw new IllegalStateException("whatsapp-reply was not accepted by notification service");
        }
        if (!message.equals(body)) action.setSentBody(message);

        // The text is out. An attachment that fails now must not turn the action into FAILED (the
        // person already has the reply), but it must not vanish either: the failure is written on
        // the action so the counsellor sees what was promised and not delivered.
        java.util.List<String> undelivered = new java.util.ArrayList<>();
        for (var a : assets) {
            if ("link".equals(a.getMediaType())) continue;
            try {
                JsonNode r = clients.sendWhatsAppMedia(action.getInstituteId(), subject.getPhone(), a.getMediaType(),
                        a.getUrl(), a.getTitle(), a.getFilename(), action.getId());
                if (r == null || !r.path("accepted").asBoolean(false)) undelivered.add(a.getTitle());
            } catch (Exception e) {
                log.warn("Asset attachment {} not delivered for action {}: {}", a.getId(), action.getId(), e.getMessage());
                undelivered.add(a.getTitle());
            }
        }
        if (!undelivered.isEmpty()) {
            String note = "Attachment not delivered: " + String.join(", ", undelivered)
                    + " — send it to this person by hand.";
            action.setErrorMessage(note);
            action.setRationale(truncate((action.getRationale() == null ? "" : action.getRationale() + " · ") + note, 4000));
        }
    }

    /** The assets a REPLY carries (ids in variables_json), restricted to this engine's own assets. */
    private java.util.List<vacademy.io.admin_core_service.features.engagement.entity.EngagementAsset>
            assetsFor(EngagementAction action) {
        String ids = parseVariables(action.getVariablesJson()).get(VAR_ASSET_IDS);
        if (assetService == null || ids == null || ids.isBlank() || action.getEngineId() == null) return java.util.List.of();
        return assetService.resolve(action.getEngineId(), java.util.Arrays.stream(ids.split(","))
                .map(String::trim).filter(x -> !x.isEmpty()).toList());
    }

    private void writeReachoutTimeline(EngagementAction action, EngagementMember member,
                                       Subject subject, String body, String actorId) {
        try {
            // Only leads have an audience_response timeline anchor; a pure learner has no lead
            // journey, so skip (their student communication timeline already shows the send via
            // notification_log). Lead → REACHOUT so a counsellor sees the engine already acted.
            if (member.getAudienceResponseId() == null) return;
            Map<String, Object> metadata = Map.of(
                    "engine_id", action.getEngineId(),
                    "action_id", action.getId(),
                    "channel", action.getChannel() != null ? action.getChannel() : "",
                    "rationale", action.getRationale() != null ? action.getRationale() : "");
            timelineEventService.logJourneyEvent(
                    "AUDIENCE_RESPONSE", member.getAudienceResponseId(),
                    LeadJourneyActionType.REACHOUT,
                    "ENGAGEMENT_ENGINE", actorId, "Engagement Engine",
                    "Engagement message sent (" + action.getChannel() + ")",
                    truncate(body, 280),
                    metadata,
                    member.getUserId());
        } catch (Exception e) {
            // Timeline is a side-effect — never fail the send because the journal write failed.
            log.warn("Failed to write REACHOUT timeline for action {}: {}", action.getId(), e.getMessage());
        }
    }

    private void requireAccepted(UnifiedSendResponse resp, String what) {
        if (resp == null || resp.getAccepted() < 1) {
            UnifiedSendResponse.RecipientResult first = resp != null && resp.getResults() != null
                    && !resp.getResults().isEmpty() ? resp.getResults().get(0) : null;
            String err = first != null ? first.getError() : "send not accepted";
            RuntimeException typed = notAccepted(what, first != null ? first.getStatus() : null, err,
                    resp != null ? resp.getStatus() : null, Instant.now());
            if (typed != null) throw typed;
            throw new IllegalStateException(what + " send not accepted: " + err);
        }
    }

    /**
     * Q6: what a definite "not sent" from notification_service means, or null for an unknown failure
     * (which stays FAILED: the message may have gone). {@code what} is "email" or "whatsapp".
     */
    static RuntimeException notAccepted(String what, String status, String error, String batchStatus, Instant now) {
        String channel = "email".equals(what) ? "EMAIL" : "WHATSAPP";
        String s = status != null ? status.toUpperCase(java.util.Locale.ROOT) : "";
        String e = error != null ? error : "";
        switch (s) {
            case "QUEUED", "RATE_LIMITED" -> {
                return new SendLaterException("Not sent yet: the " + what + " provider is throttling. Trying again shortly.",
                        now.plus(THROTTLE_RETRY));
            }
            case "CAPPED", "DEFERRED" -> {
                return new SendLaterException("Not sent yet: this sender's daily limit is reached. Trying again later.",
                        now.plus(CAP_RETRY));
            }
            case "BLOCKED_NO_CREDITS" -> {
                return new SendLaterException("Not sent yet: the institute has no free messages or credits left. "
                        + "Trying again later.", now.plus(CAP_RETRY));
            }
            case "SKIPPED_UNSUBSCRIBED" -> {
                return new NotReachableException("Not sent: this person unsubscribed from the institute's "
                        + ("EMAIL".equals(channel) ? "emails" : "WhatsApp messages") + ".", channel);
            }
            case "SKIPPED_OPT_OUT" -> {
                return new NotReachableException("Not sent: this number replied STOP to the institute.", channel);
            }
            case "SKIPPED_BLOCKED" -> {
                return new NotReachableException("Not sent: this email address is blocked (it bounced).", channel);
            }
            default -> { }
        }
        if ("INSUFFICIENT_CREDITS".equalsIgnoreCase(batchStatus)) {
            return new SendLaterException("Not sent yet: the institute has no free messages or credits left. "
                    + "Trying again later.", now.plus(CAP_RETRY));
        }
        // WhatsApp throttling comes back as a FAILED result with Meta's code in the text.
        if ("WHATSAPP".equals(channel) && (e.contains("130429") || e.contains("131056") || e.contains("131048")
                || e.toLowerCase(java.util.Locale.ROOT).contains("rate limit"))) {
            return new SendLaterException("Not sent yet: WhatsApp is limiting how fast this number may send. "
                    + "Trying again shortly.", now.plus(Duration.ofHours(1)));
        }
        return null;
    }

    /**
     * Q8: false only on evidence that the template stopped: the engine has a proposal with this name, none
     * of its versions is live, and one was paused by Meta, retired or replaced. A template that is not the
     * engine's own (an AI-call rule sends the institute's own Meta template) is never blocked here.
     */
    private boolean templateStillApproved(EngagementAction action) {
        if (templateRepository == null || action.getEngineId() == null
                || EngagementAction.SOURCE_AI_CALL.equals(action.getSource())) return true;
        try {
            return !templateStopped(templateRepository.statusesByName(action.getEngineId(), action.getInstituteId(),
                    action.getTemplateName().trim()));
        } catch (Exception e) {
            log.warn("Template check failed for action {}, sending: {}", action.getId(), e.getMessage());
            return true;
        }
    }

    /** Q8: the statuses of one template name show it stopped (and no version of it is live). */
    static boolean templateStopped(List<String> statuses) {
        if (statuses == null || statuses.isEmpty()) return false;
        boolean live = statuses.stream().anyMatch(s -> "META_APPROVED".equals(s) || "META_RECATEGORISED".equals(s));
        boolean stopped = statuses.stream().anyMatch(s -> "META_DISABLED".equals(s) || "WITHDRAWN".equals(s)
                || "SUPERSEDED".equals(s));
        return stopped && !live;
    }

    /** Q6: remember that this channel cannot reach the person (memory_json.unreachable), for the decision. */
    private void markUnreachable(String memberId, String channel, String why, Instant now) {
        try {
            // jsonb_set does not create a missing parent, so the whole object is written.
            com.fasterxml.jackson.databind.node.ObjectNode marks = objectMapper.createObjectNode();
            EngagementMember m = memberRepository.findById(memberId).orElse(null);
            if (m != null && m.getMemoryJson() != null) {
                JsonNode old = objectMapper.readTree(m.getMemoryJson()).path(EngagementDecisionService.MEMORY_UNREACHABLE);
                if (old.isObject()) marks.setAll((com.fasterxml.jackson.databind.node.ObjectNode) old);
            }
            marks.set(channel, objectMapper.createObjectNode().put("why", why == null ? "" : why).put("at", now.toString()));
            memberRepository.setMemoryFact(memberId, "{" + EngagementDecisionService.MEMORY_UNREACHABLE + "}",
                    marks.toString(), now);
        } catch (Exception e) {
            log.warn("Could not mark {} unreachable for member {}: {}", channel, memberId, e.getMessage());
        }
    }

    /** The engine looks at this person again soon, to choose another message (Q6/Q8). */
    private void wakeAfterNotSent(String memberId, Instant now) {
        try {
            memberRepository.wake(List.of(memberId), now, now.plus(WAKE_AFTER_NOT_SENT),
                    EngagementWakeService.NOT_SENT, false, false);
        } catch (Exception e) {
            log.warn("Could not wake member {} after a send that cannot go: {}", memberId, e.getMessage());
        }
    }

    /** At least a decision lease out, so a wake never shortens a lease in progress (see wake). */
    static final Duration WAKE_AFTER_NOT_SENT = Duration.ofMinutes(16);

    /**
     * The engine's email sender: channels.EMAIL.emailType names one of the institute's sender nodes
     * (EMAIL_SETTING.data.&lt;type&gt;), e.g. a dedicated outreach address whose node carries the
     * unsubscribe footer and a daily cap. Unset → the transactional sender, as before.
     */
    private String emailTypeFor(EngagementAction action) {
        // An answer leaves from the address the person wrote to, whatever the engine sends from today.
        String answeringFrom = "REPLY".equalsIgnoreCase(action.getKind())
                ? parseVariables(action.getVariablesJson()).get(VAR_REPLY_EMAIL_TYPE) : null;
        if (answeringFrom != null && !answeringFrom.isBlank()) return answeringFrom;
        EngagementEngine engine = action.getEngineId() == null ? null
                : engineRepository.findById(action.getEngineId()).orElse(null);
        if (engine == null || engine.getChannels() == null) return DEFAULT_EMAIL_TYPE;
        JsonNode type;
        try {
            type = objectMapper.readTree(engine.getChannels()).path("EMAIL").path("emailType");
        } catch (Exception e) {
            // Never fall back to the transactional sender here: an outreach engine's mail would
            // then leave as the institute's OTP/receipt address.
            throw new SendRejectedException("This engine's email settings can't be read, so nothing was sent.");
        }
        return type.isTextual() && !type.asText().isBlank() ? type.asText().trim() : DEFAULT_EMAIL_TYPE;
    }

    /** The AI draft is plain text; EmailService renders emailBody as HTML, so preserve line breaks. */
    private String toHtml(String plain) {
        if (plain == null) return "";
        String escaped = plain
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<p>" + escaped.replace("\n\n", "</p><p>").replace("\n", "<br/>") + "</p>";
    }

    private String deriveSubject(String body) {
        String firstLine = body != null ? body.strip().split("\n", 2)[0] : "A message for you";
        if (firstLine.isBlank()) firstLine = "A message for you";
        return firstLine.length() > 120 ? firstLine.substring(0, 117) + "..." : firstLine;
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new java.util.ArrayList<>();
        if (a != null) a.forEach(m -> out.add("missing " + m));
        if (b != null) out.addAll(b);
        return out;
    }

    private Map<String, String> parseVariables(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructMapType(java.util.HashMap.class, String.class, String.class));
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String truncate(String s, int n) {
        if (s == null) return null;
        return s.length() <= n ? s : s.substring(0, n);
    }

    private static String cap(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 1000);
    }

    /** F4: the assets of an email answer as a list of links (title → its URL). Empty when there are none. */
    static String assetLinksHtml(java.util.List<vacademy.io.admin_core_service.features.engagement.entity.EngagementAsset> assets) {
        if (assets == null || assets.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("<ul>");
        for (var a : assets) {
            if (a.getUrl() == null || a.getUrl().isBlank()) continue;
            String title = a.getTitle() != null && !a.getTitle().isBlank() ? a.getTitle() : "Document";
            sb.append("<li><a href=\"").append(a.getUrl().replace("\"", "%22")).append("\">")
              .append(title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")).append("</a></li>");
        }
        return sb.length() == 4 ? "" : sb.append("</ul>").toString();
    }
}
