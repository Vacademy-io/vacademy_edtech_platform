package vacademy.io.notification_service.features.send.service;

import vacademy.io.notification_service.util.LogMask;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.notification_service.features.credential_text.CredentialMailText;
import vacademy.io.notification_service.features.credential_text.CredentialWhatsAppText;
import vacademy.io.notification_service.features.credential_text.KeptText;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingClass;
import vacademy.io.notification_service.features.email_billing.EmailBillingClassifier;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.email_billing.EmailUnits;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppOptOutStore;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.service.UserAnnouncementPreferenceService;
import vacademy.io.notification_service.features.firebase_notifications.rules.PushOutcome;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;
import vacademy.io.notification_service.features.send.dto.SendBatchSummaryDTO;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.DeliveryStatusDTO;
import vacademy.io.notification_service.features.send.entity.SendBatch;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.features.notification_log.MessageOriginPayload;
import vacademy.io.notification_service.features.notification_log.service.NotificationLogAttachmentStore;
import vacademy.io.notification_service.service.WhatsAppService;
import vacademy.io.common.logging.SentryLogger;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class UnifiedSendService implements SendChannelRouter {

    private final WhatsAppService whatsAppService;
    private final EmailService emailService;
    private final PushNotificationService pushNotificationService;
    private final SendBatchRepository sendBatchRepository;
    private final ObjectMapper objectMapper;
    private final BatchProcessorService batchProcessorService;
    private final NotificationTemplateRepository notificationTemplateRepository;
    private final UserAnnouncementPreferenceService userAnnouncementPreferenceService;
    private final EmailCcResolver emailCcResolver;
    private final NotificationLogRepository notificationLogRepository;
    private final AdminCoreServiceClient adminCoreServiceClient;
    private final EmailBillingGate emailBillingGate;
    private final BlockedEmailStore blockedEmailStore;

    /**
     * Numbers that replied STOP to an institute, by phone. Field-injected (not in the constructor) so the
     * many tests that build this service by hand are untouched; a null store simply skips the check.
     */
    @org.springframework.beans.factory.annotation.Autowired
    private WhatsAppOptOutStore whatsAppOptOutStore;

    /**
     * Files of already-sent emails, for {@code resendAttachmentsOfLogId}. Setter-injected and
     * optional, so services built by hand in tests need no change; without it a resend goes
     * without attachments, as before.
     */
    private NotificationLogAttachmentStore notificationLogAttachmentStore;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNotificationLogAttachmentStore(NotificationLogAttachmentStore store) {
        this.notificationLogAttachmentStore = store;
    }

    /** What the history keeps of a mail that tells a person their password. */
    private CredentialMailText credentialMailText = CredentialMailText.keeping();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCredentialMailText(CredentialMailText credentialMailText) {
        this.credentialMailText = credentialMailText;
    }

    private static final int SYNC_THRESHOLD = 100;
    /** Push goes out device by device, so the caller only waits for a handful of people. */
    private static final int PUSH_SYNC_THRESHOLD = 10;
    /** Most learner ids one request may carry; a larger send comes in parts under one sourceId. */
    static final int MAX_LEARNERS_PER_REQUEST = 10_000;

    @PostConstruct
    public void init() {
        // Wire ourselves into BatchProcessorService to break circular dependency
        batchProcessorService.setChannelRouter(this);
        batchProcessorService.setLearnerRows(adminCoreServiceClient::getLearnerRows);
    }

    /** True when the request names learners by id instead of listing recipients. */
    static boolean hasLearners(UnifiedSendRequest request) {
        return request.getLearners() != null;
    }

    /** How many people the request is for: its learners, or its listed recipients. */
    static int recipientCount(UnifiedSendRequest request) {
        if (hasLearners(request)) {
            List<String> ids = request.getLearners().getUserIds();
            return ids == null ? 0 : ids.size();
        }
        return request.getRecipients() == null ? 0 : request.getRecipients().size();
    }

    /**
     * Main entry point. Routes by channel, decides sync vs async based on recipient count.
     */
    public UnifiedSendResponse send(UnifiedSendRequest request) {
        validateRequest(request);

        int recipientCount = recipientCount(request);

        // forceAsync: bulk callers opt into the durable batch queue even under the
        // threshold — a sync multi-recipient loop can exceed the caller's HTTP read
        // timeout while delivery keeps running here (caller sees a spurious failure).
        boolean forceAsync = Boolean.TRUE.equals(request.getForceAsync()) && recipientCount > 1;

        // A multi-recipient email the institute cannot pay for is refused whole, before anything
        // goes out or is queued: no half-sent campaign, and no thousands of blocked copies stored.
        UnifiedSendResponse refused = refuseEmailWithoutCredits(request);
        if (refused != null) {
            return refused;
        }

        // Learners given by id are always a queued batch: their rows are read while it sends.
        if (recipientCount <= syncThreshold(request.getChannel()) && !forceAsync && !hasLearners(request)) {
            return routeSync(request);
        }

        return queueForAsync(request);
    }

    static int syncThreshold(String channel) {
        return "PUSH".equalsIgnoreCase(channel) || "SYSTEM_ALERT".equalsIgnoreCase(channel)
                ? PUSH_SYNC_THRESHOLD : SYNC_THRESHOLD;
    }

    @Override
    public UnifiedSendResponse routeSync(UnifiedSendRequest request) {
        String channel = request.getChannel().toUpperCase();

        switch (channel) {
            case "WHATSAPP":
                return sendWhatsApp(request);
            case "EMAIL":
                return sendEmail(request);
            case "PUSH":
                return sendPush(request);
            case "SYSTEM_ALERT":
                return sendSystemAlert(request);
            default:
                throw new IllegalArgumentException("Unsupported channel: " + channel);
        }
    }

    // ==================== Email billing ====================

    /** Billing class of an EMAIL request, from the caller's explicit class, its source and the raw template. */
    EmailBillingClass emailBillingClass(UnifiedSendRequest request, String templateSubject, String templateBody) {
        UnifiedSendRequest.SendOptions o = request.getOptions();
        return EmailBillingClassifier.classify(request.getInstituteId(),
                o == null ? null : EmailBillingClass.parse(o.getBillingClass()),
                o == null ? null : o.getSource(), templateSubject, templateBody);
    }

    /**
     * Null when the send may go ahead; otherwise the response refusing it because the institute's
     * free allowance and credits do not cover every recipient. Single sends are left to the
     * per-email check in EmailService, which keeps the email for a later resend.
     */
    UnifiedSendResponse refuseEmailWithoutCredits(UnifiedSendRequest request) {
        int listed = recipientCount(request);
        if (!"EMAIL".equalsIgnoreCase(request.getChannel()) || listed < 2) {
            return null;
        }
        UnifiedSendRequest.SendOptions opts = request.getOptions() != null
                ? request.getOptions() : UnifiedSendRequest.SendOptions.builder().build();
        String subject = opts.getEmailSubject();
        String body = opts.getEmailBody();
        if ((subject == null || body == null) && request.getTemplateName() != null && !request.getTemplateName().isEmpty()) {
            try {
                Optional<NotificationTemplate> t = notificationTemplateRepository
                        .findByInstituteIdAndNameAndChannelType(request.getInstituteId(), request.getTemplateName(), "EMAIL");
                if (t.isPresent()) {
                    if (subject == null) subject = t.get().getSubject();
                    if (body == null) body = t.get().getContent();
                }
            } catch (Exception e) {
                log.debug("Template lookup for the email credit check failed: {}", e.getMessage());
            }
        }
        EmailBillingClass cls = emailBillingClass(request, subject, body);
        if (!emailBillingGate.enforcedFor(request.getInstituteId(), cls)) {
            return null;
        }
        List<String> copies = opts.getCc() != null && !opts.getCc().isEmpty() ? opts.getCc() : List.of();
        if (copies.isEmpty()) {
            EmailCcResolver.CopyRecipients resolved = emailCcResolver.resolve(request.getInstituteId(), opts.getSource());
            if (!resolved.isEmpty()) {
                copies = resolved.cc();
            }
        }
        long units = 0;
        if (hasLearners(request)) {
            // Learners given by id carry no attachments; the app sends only those with an address.
            units = (long) listed * EmailUnits.of(copies, 0);
        } else {
            for (UnifiedSendRequest.Recipient r : request.getRecipients()) {
                if (r.getEmail() == null || r.getEmail().isEmpty()) {
                    continue;
                }
                long bytes = 0;
                if (r.getAttachments() != null) {
                    for (UnifiedSendRequest.Attachment a : r.getAttachments()) {
                        if (a.getContentBase64() != null) {
                            bytes += a.getContentBase64().length() * 3L / 4;
                        }
                    }
                }
                units += EmailUnits.of(copies, bytes);
            }
        }
        String sendId = opts.getSourceId();
        boolean laterPart = opts.getPlannedTotal() != null && sendId != null && !sendId.isBlank()
                && sendBatchRepository.existsByInstituteIdAndSourceId(request.getInstituteId(), sendId);
        units = wholeSendUnits(units, listed, opts.getPlannedTotal(), laterPart);
        EmailBillingGate.Estimate estimate = emailBillingGate.estimate(request.getInstituteId(), cls,
                (int) Math.min(units, Integer.MAX_VALUE));
        if (estimate.allowed()) {
            return null;
        }
        blockedEmailStore.notifyBlocked(request.getInstituteId());
        String error = "Not sent: these emails need " + estimate.credits() + " credits and the institute has "
                + estimate.availableCredits() + " available. Add credits, then send again.";
        log.warn("Refused email send of {} unit(s) for institute {}: {}", units, request.getInstituteId(), error);
        int total = listed;
        List<UnifiedSendResponse.RecipientResult> results = total <= SYNC_THRESHOLD && !hasLearners(request)
                ? request.getRecipients().stream().map(r -> UnifiedSendResponse.RecipientResult.builder()
                        .email(r.getEmail()).success(false).status("BLOCKED_NO_CREDITS").error(error).build())
                        .collect(Collectors.toList())
                : List.of();
        return UnifiedSendResponse.builder()
                .total(total).accepted(0).failed(total)
                .status("INSUFFICIENT_CREDITS").results(results).build();
    }

    /**
     * Units to check credits for. The first part of a send that arrives in parts stands for the whole
     * send (its units scaled up to plannedTotal), so an institute short of credits is refused before
     * anything goes out. Later parts were covered by that check and are counted on their own.
     */
    static long wholeSendUnits(long partUnits, int partSize, Integer plannedTotal, boolean laterPart) {
        if (laterPart || plannedTotal == null || partSize <= 0 || plannedTotal <= partSize) {
            return partUnits;
        }
        return (long) Math.ceil(partUnits * (plannedTotal / (double) partSize));
    }

    // ==================== Attribution gating ====================

    /**
     * The correlation/attribution contract (options.source → notification_log.source,
     * options.sourceId → correlation_id, per-recipient userId on email rows) is live for
     * Engagement Engine sends only. Other callers (announcements, campaigns) already write
     * their own per-recipient log rows keyed on the legacy source values — threading their
     * options through would change those rows' values and double-attribute per-user views.
     */
    public static final String ENGAGEMENT_ENGINE_SOURCE = "ENGAGEMENT_ENGINE";
    /** SendOptions.source set by EmailInboxService.sendReply; logged as-is so replies are distinguishable from campaigns. */
    public static final String INBOX_REPLY_SOURCE = "EMAIL_INBOX";
    /**
     * notification_log.source of the SMTP row for every other plain (non-engine, non-inbox) send —
     * including an announcement's real HTML send. EmailThreadMerger pairs announcement rows only
     * with rows carrying this source.
     */
    public static final String PLAIN_LOG_SOURCE = "unified-send";

    /** Source written on the SMTP notification_log row for a plain send — see {@link #PLAIN_LOG_SOURCE}. */
    static String plainLogSource(String optsSource) {
        return INBOX_REPLY_SOURCE.equals(optsSource) ? INBOX_REPLY_SOURCE : PLAIN_LOG_SOURCE;
    }

    /** The files kept for the email being resent; null when there is none or no store. */
    private NotificationLogAttachmentStore.StoredAttachments loadResendAttachments(String logId) {
        if (logId == null || logId.isBlank() || notificationLogAttachmentStore == null) {
            return null;
        }
        try {
            return notificationLogAttachmentStore.load(logId);
        } catch (Exception e) {
            log.warn("Could not read attachments of email log {} for resend: {}", logId, e.getMessage());
            return null;
        }
    }

    /**
     * The original email's files when {@code email} is the address it went to, in the same institute;
     * empty otherwise. The send endpoint is open, so this match is what stops a log id from sending
     * someone's invoice to a different address.
     */
    static Map<String, byte[]> resentAttachmentsFor(NotificationLogAttachmentStore.StoredAttachments stored,
            String email, String instituteId) {
        if (stored == null || stored.files() == null || stored.files().isEmpty() || email == null) {
            return Map.of();
        }
        boolean sameRecipient = stored.recipient() != null && stored.recipient().trim().equalsIgnoreCase(email.trim());
        boolean sameInstitute = stored.instituteId() != null && stored.instituteId().equals(instituteId);
        return sameRecipient && sameInstitute ? stored.files() : Map.of();
    }

    /**
     * Keys an EMAIL log row stores beside its subject: the template it was built from (the
     * display-only logTemplateName, else the template this request looked up) and who sent it
     * (originType / originId / originName, e.g. an admin resending from the student timeline).
     */
    static Map<String, String> emailLogMeta(UnifiedSendRequest request, UnifiedSendRequest.SendOptions opts) {
        Map<String, String> meta = new HashMap<>();
        String template = opts != null && opts.getLogTemplateName() != null && !opts.getLogTemplateName().isBlank()
                ? opts.getLogTemplateName()
                : request.getTemplateName();
        if (template != null && !template.isBlank()) {
            meta.put(EmailService.TEMPLATE_NAME_PAYLOAD_KEY, template);
        }
        if (opts != null && opts.getOriginType() != null && !opts.getOriginType().isBlank()) {
            meta.put(MessageOriginPayload.TYPE_KEY, opts.getOriginType());
            if (opts.getOriginId() != null) meta.put(MessageOriginPayload.ID_KEY, opts.getOriginId());
            if (opts.getOriginName() != null) meta.put(MessageOriginPayload.NAME_KEY, opts.getOriginName());
        }
        return meta;
    }

    private boolean isEngagementEngineSend(UnifiedSendRequest request) {
        return request.getOptions() != null
                && ENGAGEMENT_ENGINE_SOURCE.equals(request.getOptions().getSource());
    }

    // ==================== WhatsApp ====================

    private UnifiedSendResponse sendWhatsApp(UnifiedSendRequest request) {
        List<UnifiedSendResponse.RecipientResult> results = new ArrayList<>();

        String requestedLanguage = request.getLanguageCode() != null && !request.getLanguageCode().isBlank()
                ? request.getLanguageCode() : "en";
        // The chosen number's own copy of the template, when it has one (its header and {{n}}
        // count are what that account approved); else the default number's.
        String chosenSender = request.getOptions() != null
                ? blankToNull(request.getOptions().getWhatsappSender()) : null;
        Optional<NotificationTemplate> storedTemplate = chosenSender != null
                ? findWhatsAppTemplateOnNumber(request.getInstituteId(), request.getTemplateName(),
                        requestedLanguage, chosenSender)
                : Optional.empty();
        if (storedTemplate.isEmpty()) {
            storedTemplate = findWhatsAppTemplate(request.getInstituteId(), request.getTemplateName(),
                    requestedLanguage);
        }
        // Callers that only know the template's name ask for "en", and a resend repeats whatever
        // the first send asked for. Meta refuses a language the template does not have (#132001).
        String langCode = requestedLanguage;
        if (storedTemplate.isEmpty() || "DELETED".equals(storedTemplate.get().getStatus())) {
            Optional<NotificationTemplate> onlyVersion = findOnlyApprovedWhatsAppTemplate(
                    request.getInstituteId(), request.getTemplateName(), chosenSender);
            if (onlyVersion.isPresent()) {
                storedTemplate = onlyVersion;
                langCode = onlyVersion.get().getLanguage();
                log.info("WhatsApp template {} has no '{}' version for institute {}; sending its '{}' version",
                        request.getTemplateName(), requestedLanguage, request.getInstituteId(), langCode);
            }
        }

        // Phase 3: Resolve named variables → positional using stored template
        Map<String, Integer> nameToPosition = resolveTemplateVariablePositions(storedTemplate);
        // {{n}} count of the approved body; WhatsAppService drops undeclared params on the Meta path.
        Integer declaredBodyParams = storedTemplate
                .map(t -> WhatsAppService.countBodyPlaceholders(t.getBodyText())).orElse(null);

        // A template approved with a media header (IMAGE/VIDEO/DOCUMENT) must be sent WITH that
        // header component — Meta rejects the message otherwise: #132012 "header: Format
        // mismatch, expected DOCUMENT, received UNKNOWN". Callers that only know the template
        // name (the Inbox composer, automations, chatbot hand-offs) carry no file, so the sample
        // the template was approved with is the default. An explicit options/_headerUrl still wins.
        String templateHeaderType = storedTemplate.map(UnifiedSendService::mediaHeaderType).orElse(null);
        String templateHeaderUrl = templateHeaderType != null
                ? httpUrlOrNull(storedTemplate.get().getHeaderSampleUrl()) : null;
        String requestHeaderType = request.getOptions() != null
                ? blankToNull(request.getOptions().getHeaderType()) : null;
        String headerType = requestHeaderType != null ? requestHeaderType : templateHeaderType;

        List<Map<String, Map<String, String>>> bodyParams = new ArrayList<>();
        Map<String, Map<String, String>> headerParams = new HashMap<>();
        Map<String, String> headerVideoParams = new HashMap<>();
        Map<String, String> buttonUrlParams = new HashMap<>();

        for (UnifiedSendRequest.Recipient r : request.getRecipients()) {
            String phone = sanitizePhone(r.getPhone());
            if (phone == null || phone.isEmpty()) {
                results.add(UnifiedSendResponse.RecipientResult.builder()
                        .phone(r.getPhone()).success(false)
                        .status("FAILED").error("Missing phone number").build());
                // Layer 4: phone was null/empty after sanitization — log to Sentry so we can track data quality issues
                SentryLogger.logWarning("WhatsApp send skipped: missing or unsanitizable phone number",
                        Map.of(
                                "template.name", request.getTemplateName() != null ? request.getTemplateName() : "unknown",
                                "institute.id", request.getInstituteId() != null ? request.getInstituteId() : "unknown",
                                "user.id", r.getUserId() != null ? r.getUserId() : "unknown",
                                "raw.phone", LogMask.phone(r.getPhone()),
                                "layer", "4-unified-send"
                        ));
                continue;
            }

            // A stored message whose password was not kept, sent again: it would reach the person
            // without the password it is about.
            if (CredentialWhatsAppText.isMarked(r.getVariables())) {
                results.add(UnifiedSendResponse.RecipientResult.builder()
                        .phone(phone).success(false)
                        .status("FAILED")
                        .error("This message held login details, so its text is not kept. "
                                + "Share the credentials to send them again")
                        .build());
                continue;
            }

            // A number that replied STOP is refused whether or not it matches a user account: the
            // reply is matched to a user only through phone custom fields, which a sign-up lead from a
            // product list does not have, so the per-user flag below would never be set for it.
            if (isPhoneOptedOut(request.getInstituteId(), phone)) {
                log.info("Skipping WhatsApp to {}: replied STOP", LogMask.phone(phone));
                results.add(UnifiedSendResponse.RecipientResult.builder()
                        .phone(phone).success(false)
                        .status("SKIPPED_OPT_OUT")
                        .error("This number replied STOP to this institute")
                        .build());
                continue;
            }

            // Check if user has unsubscribed from WhatsApp
            if (r.getUserId() != null) {
                try {
                    if (userAnnouncementPreferenceService.isWhatsAppUnsubscribed(
                            r.getUserId(), request.getInstituteId(), phone)) {
                        log.info("Skipping WhatsApp to user {} ({}): unsubscribed", r.getUserId(), LogMask.phone(phone));
                        results.add(UnifiedSendResponse.RecipientResult.builder()
                                .phone(phone).success(false)
                                .status("SKIPPED_UNSUBSCRIBED")
                                .error("User unsubscribed from WhatsApp notifications")
                                .build());
                        continue;
                    }
                } catch (Exception ex) {
                    log.warn("Failed to check WhatsApp unsubscribe preference for user {}: {}", r.getUserId(), ex.getMessage());
                }
            }

            // Canonical aliases, restricted to names the template actually declares a
            // position for — WhatsApp params go to the provider verbatim, so we must not
            // pad the payload with a dozen unused spellings.
            Map<String, String> vars = UnifiedVariableAliases.expandForTemplate(
                    r.getVariables(), nameToPosition);

            // Convert named vars to positional if we have the template mapping
            Map<String, String> resolvedVars;
            if (!nameToPosition.isEmpty()) {
                resolvedVars = new HashMap<>();
                for (Map.Entry<String, String> entry : vars.entrySet()) {
                    Integer pos = nameToPosition.get(entry.getKey());
                    if (pos != null) {
                        resolvedVars.put(String.valueOf(pos), entry.getValue());
                    } else {
                        // Keep as-is if no mapping found (might be positional already)
                        resolvedVars.put(entry.getKey(), entry.getValue());
                    }
                }
            } else {
                resolvedVars = new HashMap<>(vars); // Copy to avoid mutating original
            }

            Map<String, Map<String, String>> userMap = new HashMap<>();
            userMap.put(phone, resolvedVars);
            bodyParams.add(userMap);

            // Header params (image/video/document) — per-recipient variable, then global options,
            // then the file the template was approved with.
            String headerUrl = null;
            if (r.getVariables() != null && r.getVariables().containsKey("_headerUrl")) {
                headerUrl = blankToNull(r.getVariables().get("_headerUrl"));
            }
            if (headerUrl == null && request.getOptions() != null) {
                headerUrl = blankToNull(request.getOptions().getHeaderUrl());
            }
            if (headerUrl == null) {
                headerUrl = templateHeaderUrl;
            }

            if (headerUrl != null) {
                if ("video".equalsIgnoreCase(headerType)) {
                    headerVideoParams.put(phone, headerUrl);
                } else {
                    headerParams.put(phone, Map.of("link", headerUrl));
                }
                // Inject into resolvedVars so WATI bulk path can read them
                resolvedVars.put("_headerUrl", headerUrl);
                if (headerType != null) resolvedVars.put("_headerType", headerType);
            }

            // Fix #2: Per-recipient button URL params from variables
            String btnUrl = null;
            if (r.getVariables() != null && r.getVariables().containsKey("_buttonUrl")) {
                btnUrl = r.getVariables().get("_buttonUrl");
            } else if (request.getOptions() != null && request.getOptions().getButtonUrlParams() != null) {
                btnUrl = request.getOptions().getButtonUrlParams().values().stream()
                        .findFirst().orElse(null);
            }
            if (btnUrl != null) {
                buttonUrlParams.put(phone, btnUrl);
                resolvedVars.put("_buttonUrl", btnUrl);
                // Preserve _buttonIndex for later extraction
                if (r.getVariables() != null && r.getVariables().containsKey("_buttonIndex")) {
                    resolvedVars.put("_buttonIndex", r.getVariables().get("_buttonIndex"));
                }
            }

            // Who is sending (e.g. a workflow), for the Inbox / timeline — lifted onto the log
            // payload by WhatsAppService and never sent to the provider (both skip "_" params).
            if (request.getOptions() != null) {
                MessageOriginPayload.putOnParams(resolvedVars, request.getOptions().getOriginType(),
                        request.getOptions().getOriginId(), request.getOptions().getOriginName());
            }
        }

        if (bodyParams.isEmpty()) {
            return UnifiedSendResponse.builder()
                    .total(request.getRecipients().size())
                    .accepted(0).failed(results.size())
                    .status("COMPLETED").results(results).build();
        }

        try {
            // Build buttonIndexParams: read from _buttonIndex variable, default to "0"
            Map<String, String> buttonIndexParams = new HashMap<>();
            for (UnifiedSendRequest.Recipient r2 : request.getRecipients()) {
                String p = sanitizePhone(r2.getPhone());
                if (p != null && buttonUrlParams.containsKey(p)) {
                    String idx = (r2.getVariables() != null) ? r2.getVariables().get("_buttonIndex") : null;
                    buttonIndexParams.put(p, idx != null ? idx : "0");
                }
            }

            List<WhatsAppService.WhatsAppSendResult> waResults = whatsAppService.sendWhatsappMessagesDetailed(
                    request.getTemplateName(),
                    bodyParams,
                    headerParams.isEmpty() ? null : headerParams,
                    headerVideoParams.isEmpty() ? null : headerVideoParams,
                    buttonUrlParams.isEmpty() ? null : buttonUrlParams,
                    buttonIndexParams.isEmpty() ? null : buttonIndexParams,
                    langCode,
                    headerType,
                    request.getInstituteId(),
                    // Attribution (→ notification_log.source / correlation_id) is threaded for
                    // ENGAGEMENT_ENGINE sends ONLY: the engine stamps sourceId=action_id so its
                    // ledger joins reads/replies back to the exact decision. Every other caller
                    // (announcements, campaigns) keeps its legacy row values byte-identical —
                    // announcement stats/timeline consumers key on the old source strings.
                    isEngagementEngineSend(request) ? request.getOptions().getSource() : null,
                    isEngagementEngineSend(request) ? request.getOptions().getSourceId() : null,
                    declaredBodyParams,
                    request.getOptions() != null ? blankToNull(request.getOptions().getWhatsappSender()) : null);

            if (waResults != null) {
                for (WhatsAppService.WhatsAppSendResult r : waResults) {
                    // Carry the provider's rejection reason through to the caller. Previously
                    // this collapsed to a bare false and every failure surfaced as error:null,
                    // making WhatsApp failures undiagnosable from the API response alone.
                    results.add(UnifiedSendResponse.RecipientResult.builder()
                            .phone(r.phone())
                            .success(r.success())
                            .status(r.success() ? "SENT" : "FAILED")
                            .error(r.success() ? null : r.error())
                            // The wamid, so the caller can follow up on what the provider actually
                            // did with the message — "accepted" is all this response can ever mean.
                            .messageId(r.messageId())
                            .build());
                }
            }
        } catch (Exception e) {
            log.error("WhatsApp send failed for institute {}: {}", request.getInstituteId(), e.getMessage(), e);
            SentryLogger.logError(e, "WhatsApp send failed in UnifiedSendService",
                    Map.of(
                            "template.name", request.getTemplateName() != null ? request.getTemplateName() : "unknown",
                            "institute.id", request.getInstituteId() != null ? request.getInstituteId() : "unknown",
                            "recipient.count", String.valueOf(bodyParams.size()),
                            "layer", "4-unified-send"
                    ));
            for (Map<String, Map<String, String>> userMap : bodyParams) {
                for (String phone : userMap.keySet()) {
                    results.add(UnifiedSendResponse.RecipientResult.builder()
                            .phone(phone).success(false)
                            .status("FAILED").error(e.getMessage()).build());
                }
            }
        }

        int sent = (int) results.stream().filter(UnifiedSendResponse.RecipientResult::isSuccess).count();
        int failed = results.size() - sent;

        return UnifiedSendResponse.builder()
                .total(results.size()).accepted(sent).failed(failed)
                .status(failed == 0 ? "COMPLETED" : "PARTIAL")
                .results(results).build();
    }

    // ==================== Email ====================

    private UnifiedSendResponse sendEmail(UnifiedSendRequest request) {
        List<UnifiedSendResponse.RecipientResult> results = new ArrayList<>();
        UnifiedSendRequest.SendOptions opts = request.getOptions() != null
                ? request.getOptions()
                : UnifiedSendRequest.SendOptions.builder().build();

        // Resolve email template if templateName is provided (look up from notification_template)
        String templateSubject = opts.getEmailSubject();
        String templateBody = opts.getEmailBody();
        String previewText = opts.getPreviewText();

        if (request.getTemplateName() != null && !request.getTemplateName().isEmpty()) {
            try {
                Optional<NotificationTemplate> templateOpt = notificationTemplateRepository
                        .findByInstituteIdAndNameAndChannelType(
                                request.getInstituteId(), request.getTemplateName(), "EMAIL");
                if (templateOpt.isPresent()) {
                    NotificationTemplate tmpl = templateOpt.get();
                    // Only override subject/body from template if NOT already provided via SendOptions
                    if (templateSubject == null && tmpl.getSubject() != null) templateSubject = tmpl.getSubject();
                    if (templateBody == null && tmpl.getContent() != null) templateBody = tmpl.getContent();
                    // Read previewText from template's settingJson
                    if (previewText == null && tmpl.getSettingJson() != null) {
                        try {
                            Object settingObj = tmpl.getSettingJson();
                            if (settingObj instanceof Map) {
                                Object pt = ((Map<?, ?>) settingObj).get("previewText");
                                if (pt != null) previewText = pt.toString();
                            } else if (settingObj instanceof String) {
                                Map<String, Object> settings = objectMapper.readValue((String) settingObj, Map.class);
                                Object pt = settings.get("previewText");
                                if (pt != null) previewText = pt.toString();
                            }
                        } catch (Exception ex) {
                            log.debug("Could not parse previewText from settingJson: {}", ex.getMessage());
                        }
                    }
                    log.debug("Resolved email template '{}' for institute {}",
                            request.getTemplateName(), request.getInstituteId());
                } else {
                    log.warn("Email template '{}' not found for institute {}, using options",
                            request.getTemplateName(), request.getInstituteId());
                }
            } catch (Exception e) {
                log.warn("Failed to resolve email template '{}': {}", request.getTemplateName(), e.getMessage());
            }
        }

        // Inject preview text as hidden div at the start of the email body
        log.info("Preview text for email: {}", LogMask.length(previewText));
        if (previewText != null && !previewText.isEmpty() && templateBody != null) {
            // HTML-escape to prevent XSS injection
            String safeText = previewText
                    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;").replace("'", "&#39;");
            // Gmail/Outlook need whitespace padding after the text to prevent them
            // from pulling visible body content into the preview area.
            // &#847; (combining grapheme joiner) is invisible and fills the space.
            StringBuilder padding = new StringBuilder();
            for (int i = 0; i < 100; i++) {
                padding.append("&#847; &#8199; &#65279; ");
            }
            String previewHtml = "<div style=\"display:none;font-size:1px;color:#ffffff;line-height:1px;"
                    + "max-height:0px;max-width:0px;opacity:0;overflow:hidden;\">"
                    + safeText + padding + "</div>";
            // Insert after <body> tag if present, otherwise prepend
            if (templateBody.toLowerCase().contains("<body")) {
                // quoteReplacement prevents $1/$2 in preview text from corrupting the regex replacement
                String escaped = java.util.regex.Matcher.quoteReplacement(previewHtml);
                templateBody = templateBody.replaceFirst("(?i)(<body[^>]*>)", "$1" + escaped);
                log.info("Injected preview text after <body> tag");
            } else {
                templateBody = previewHtml + templateBody;
                log.info("Prepended preview text to email body");
            }
        }

        // Resolve emailType and fromAddress ONCE before the loop (same for all recipients in a batch)
        boolean commercialBulk = Boolean.TRUE.equals(opts.getCommercialBulk()) && request.getInstituteId() != null;
        String emailType = commercialBulk
                ? bulkEmailType(opts.getEmailType(), true,
                        emailService.resolveFromEmailAddress(request.getInstituteId(), "PROMOTIONAL_EMAIL"),
                        emailService.resolveFromEmailAddress(request.getInstituteId(), "UTILITY_EMAIL"))
                : chosenEmailType(request, opts, emailBillingClass(request, templateSubject, templateBody));
        String fromForUnsubCheck = null;
        if (request.getInstituteId() != null) {
            try {
                fromForUnsubCheck = opts.getFromEmail();
                if (fromForUnsubCheck == null || fromForUnsubCheck.isBlank()) {
                    fromForUnsubCheck = emailService.resolveFromEmailAddress(request.getInstituteId(), emailType);
                }
            } catch (Exception ex) {
                log.warn("Failed to resolve from address for unsubscribe check: {}", ex.getMessage());
            }
        }

        // Resolve copy (CC/BCC) recipients ONCE before the loop — this hits the settings table,
        // so resolving per-recipient would issue one query per learner on a bulk blast.
        // An explicit opts.cc overrides the institute config for this single send.
        List<String> copyRecipients = List.of();
        String copyMode = "BCC";
        final boolean confidential = Boolean.TRUE.equals(opts.getConfidential())
                && !credentialMailText.onlyTheText(opts);
        if (!confidential && opts.getCc() != null && !opts.getCc().isEmpty()) {
            copyRecipients = opts.getCc();
            copyMode = "CC".equalsIgnoreCase(opts.getCcMode()) ? "CC" : "BCC";
        } else {
            EmailCcResolver.CopyRecipients resolved =
                    emailCcResolver.resolve(request.getInstituteId(), opts.getSource());
            if (!resolved.isEmpty()) {
                copyRecipients = resolved.cc();
                copyMode = resolved.mode();
            }
        }
        final List<String> finalCopyRecipients = copyRecipients;
        final String finalCopyMode = copyMode;

        // Decided once per request from the caller and the raw template ({{password}} etc.).
        final EmailBillingClass billingClass = emailBillingClass(request, templateSubject, templateBody);

        // Logged source for plain (non-engine) sends. An ALLOWLIST, not a pass-through of
        // opts.source: EmailTrackingService lets users filter EMAIL rows by source, and announcement
        // sends already log their own 'announcement-service' row - passing every caller's source
        // through would double-count campaigns there. Only inbox replies need to be told apart.
        final String plainLogSource = plainLogSource(opts.getSource());

        // Template name and sender for the log row, so the student timeline can show them.
        final Map<String, String> emailLogMeta = emailLogMeta(request, opts);

        // Membership merge tags ({{practice_name}}, {{expiry_date_long}}, {{subscription_link}}, ...)
        // live in admin-core. Fetch them once for the whole batch, and only when the message
        // uses one, so ordinary sends never make the call.
        Map<String, Map<String, String>> membershipByUser = Map.of();
        if (MembershipPlaceholders.usedIn(templateSubject, templateBody)) {
            List<String> memberIds = request.getRecipients().stream()
                    .map(UnifiedSendRequest.Recipient::getUserId)
                    .filter(id -> id != null && !id.isBlank() && !id.contains("@"))
                    .distinct()
                    .toList();
            membershipByUser = adminCoreServiceClient.getMembershipPlaceholders(
                    request.getInstituteId(), memberIds);
        }

        // Optional rate limiting for bulk sends (e.g., announcements)
        com.google.common.util.concurrent.RateLimiter rateLimiter = null;
        if (opts.getRateLimitPerSecond() != null && opts.getRateLimitPerSecond() > 0) {
            rateLimiter = com.google.common.util.concurrent.RateLimiter.create(opts.getRateLimitPerSecond());
            log.info("Email rate limiting enabled: {} emails/sec", opts.getRateLimitPerSecond());
        }

        // A resend from the student timeline: the files the original email carried, read once.
        final NotificationLogAttachmentStore.StoredAttachments resendAttachments =
                loadResendAttachments(opts.getResendAttachmentsOfLogId());

        for (UnifiedSendRequest.Recipient r : request.getRecipients()) {
            String email = r.getEmail();
            if (email == null || email.isEmpty()) {
                results.add(UnifiedSendResponse.RecipientResult.builder()
                        .email(email).success(false)
                        .status("FAILED").error("Missing email").build());
                continue;
            }

            // Rate limit if configured
            if (rateLimiter != null) {
                rateLimiter.acquire();
            }

            try {
                String subject = templateSubject != null ? templateSubject : "Notification";
                String body = templateBody != null ? templateBody : "";

                // Expand the caller's variables over the canonical alias set before
                // substituting, so a template written against {{name}} still renders when
                // the caller supplied fullName/parentName (and vice versa). Callers'
                // explicit keys always win; this only adds the spellings they omitted.
                Map<String, String> vars = UnifiedVariableAliases.expand(r.getVariables());
                if (!membershipByUser.isEmpty() && r.getUserId() != null) {
                    vars = MembershipPlaceholders.fillMissing(vars, membershipByUser.get(r.getUserId()));
                }
                for (Map.Entry<String, String> var : vars.entrySet()) {
                    String placeholder = "{{" + var.getKey() + "}}";
                    String value = var.getValue() != null ? var.getValue() : "";
                    subject = subject.replace(placeholder, value);
                    body = body.replace(placeholder, value);
                }
                // Safety net: a placeholder nobody resolved must not reach a recipient as
                // literal "{{first_name}}". Drop it (and a dangling ", " after a greeting).
                subject = scrubUnresolved(subject);
                body = scrubUnresolved(body);

                // Check if user has unsubscribed from this email sender.
                // Only check when we have a valid UUID userId (not null, not an email address).
                // Callers that pass email-as-userId or null userId will skip this check;
                // the downstream EmailService.isEmailBlocked() still catches bounced emails.
                String userId = r.getUserId();
                if (userId != null && !userId.contains("@") && request.getInstituteId() != null && fromForUnsubCheck != null) {
                    try {
                        if (userAnnouncementPreferenceService.isEmailSenderUnsubscribed(
                                userId, request.getInstituteId(), emailType, fromForUnsubCheck)) {
                            log.info("Skipping email to user {} ({}): unsubscribed from {} ({})",
                                    userId, LogMask.email(email), fromForUnsubCheck, emailType);
                            results.add(UnifiedSendResponse.RecipientResult.builder()
                                    .email(email).success(false)
                                    .status("SKIPPED_UNSUBSCRIBED")
                                    .error("User unsubscribed from emails sent by " + fromForUnsubCheck + " (" + emailType + ")")
                                    .build());
                            continue;
                        }
                    } catch (Exception ex) {
                        log.warn("Failed to check unsubscribe preference for user {}: {}", userId, ex.getMessage());
                    }
                }

                // Check for attachments: the recipient's own, else (on a resend) the original email's
                EmailService.SendOutcome outcome = EmailService.SendOutcome.SENT;
                Map<String, byte[]> resentFiles = resentAttachmentsFor(resendAttachments, email,
                        request.getInstituteId());
                KeptText kept = credentialMailText.of(opts, templateSubject, templateBody, vars, subject, body);
                if (confidential) {
                    outcome = kept == KeptText.NOTE_WITHOUT_SUBJECT && credentialMailText.drops()
                            ? emailService.sendConfidentialHtmlEmail(email, subject, plainLogSource, body,
                                    request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                                    finalCopyRecipients, finalCopyMode, emailLogMeta, kept)
                            : emailService.sendConfidentialHtmlEmail(email, subject, plainLogSource, body,
                                    request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                                    finalCopyRecipients, finalCopyMode, emailLogMeta);
                } else if (kept != KeptText.FULL) {
                    outcome = sendDecided(kept, request, opts, r, subject, body, emailType,
                            finalCopyRecipients, finalCopyMode, billingClass, resentFiles, emailLogMeta);
                } else if (r.getAttachments() != null && !r.getAttachments().isEmpty()) {
                    outcome = emailService.sendAttachmentEmail(email, subject, plainLogSource, body,
                            decoded(r.getAttachments()), request.getInstituteId(), emailType,
                            finalCopyRecipients, finalCopyMode, billingClass,
                            opts.getFromEmail(), opts.getFromName());
                } else if (!resentFiles.isEmpty()) {
                    outcome = emailService.sendAttachmentEmail(email, subject, plainLogSource, body,
                            resentFiles, request.getInstituteId(), emailType,
                            finalCopyRecipients, finalCopyMode, billingClass,
                            opts.getFromEmail(), opts.getFromName(), emailLogMeta);
                } else if (isEngagementEngineSend(request)) {
                    // Engine sends carry attribution: source → notification_log.source,
                    // sourceId → correlation_id (action id), userId → user attribution
                    // (guard against callers that pass an email address as userId).
                    String engineUserId = userId != null && !userId.contains("@") ? userId : null;
                    outcome = opts.getInReplyTo() != null
                            ? emailService.sendHtmlEmailReply(email, subject, ENGAGEMENT_ENGINE_SOURCE, body,
                                    request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                                    opts.getSourceId(), engineUserId, finalCopyRecipients, finalCopyMode,
                                    opts.getInReplyTo())
                            : emailService.sendHtmlEmail(email, subject, ENGAGEMENT_ENGINE_SOURCE, body,
                                    request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                                    opts.getSourceId(), engineUserId, finalCopyRecipients, finalCopyMode);
                } else {
                    outcome = emailService.sendHtmlEmail(email, subject, plainLogSource, body,
                            request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                            null, null, finalCopyRecipients, finalCopyMode, billingClass, emailLogMeta);
                }

                // Sending controls decide the final status: an over-cap send is queued (still a
                // success from the caller's point of view), an opt-out or bounce is a skip.
                switch (outcome) {
                    case DEFERRED -> results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(true).status("DEFERRED")
                            .error("Daily cap reached for this sender - queued for the next window").build());
                    case CAPPED -> results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(false).status("CAPPED")
                            .error("Daily cap reached for this sender - not queued, the caller sends it later").build());
                    case SKIPPED_UNSUBSCRIBED -> results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(false).status("SKIPPED_UNSUBSCRIBED")
                            .error("Recipient unsubscribed from this institute's emails").build());
                    case SKIPPED_BLOCKED -> results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(false).status("SKIPPED_BLOCKED")
                            .error("Recipient address is blocklisted (bounced)").build());
                    case SKIPPED_NO_CREDITS -> results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(false).status("BLOCKED_NO_CREDITS")
                            .error("Not sent: no free emails or credits left. Kept in Email usage to resend").build());
                    default -> results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(true).status("SENT").build());
                }
            } catch (Exception e) {
                String errorMsg = e.getMessage() != null ? e.getMessage() : "Unknown error";

                // Retry-friendly: detect SES throttling errors
                // The engine re-sends a QUEUED mail by itself (Q6), so for it only a real SES throttle counts:
                // another error may have gone out, and stays FAILED.
                boolean throttled = errorMsg.contains("Throttling") || errorMsg.contains("Maximum sending rate exceeded");
                if (throttled || (!isEngagementEngineSend(request)
                        && (errorMsg.contains("Rate") || errorMsg.contains("limit")))) {
                    log.warn("Email rate limit hit for {}: {} — marking as QUEUED for retry", LogMask.email(email), errorMsg);
                    results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(false)
                            .status("QUEUED").error("Rate limited - retry later").build());
                } else {
                    log.error("Email send failed for {}: {}", LogMask.email(email), errorMsg);
                    results.add(UnifiedSendResponse.RecipientResult.builder()
                            .email(email).success(false)
                            .status("FAILED").error(errorMsg).build());
                }
            }
        }

        int sent = (int) results.stream().filter(UnifiedSendResponse.RecipientResult::isSuccess).count();
        return UnifiedSendResponse.builder()
                .total(results.size()).accepted(sent).failed(results.size() - sent)
                .status(sent == results.size() ? "COMPLETED" : "PARTIAL")
                .results(results).build();
    }

    /**
     * One mail of which {@code kept} was decided: the route and the values it would have anyway (its
     * files, the files of a resend, an engine send, a plain send). {@code kept} goes along for its row
     * in the history, and for the row it waits in if it cannot leave at once.
     */
    private EmailService.SendOutcome sendDecided(KeptText kept, UnifiedSendRequest request,
            UnifiedSendRequest.SendOptions opts, UnifiedSendRequest.Recipient r, String subject, String body,
            String emailType, List<String> cc, String ccMode, EmailBillingClass billingClass,
            Map<String, byte[]> resentFiles, Map<String, String> emailLogMeta) {
        boolean ownFiles = r.getAttachments() != null && !r.getAttachments().isEmpty();
        if (ownFiles || !resentFiles.isEmpty()) {
            return emailService.sendAttachmentEmail(r.getEmail(), subject, plainLogSource(opts.getSource()), body,
                    ownFiles ? decoded(r.getAttachments()) : resentFiles, request.getInstituteId(), emailType,
                    cc, ccMode, billingClass, opts.getFromEmail(), opts.getFromName(),
                    ownFiles ? null : emailLogMeta, kept);
        }
        if (isEngagementEngineSend(request)) {
            String userId = r.getUserId() != null && !r.getUserId().contains("@") ? r.getUserId() : null;
            return emailService.sendHtmlEmail(r.getEmail(), subject, ENGAGEMENT_ENGINE_SOURCE, body,
                    request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                    opts.getSourceId(), userId, cc, ccMode, null, null, opts.getInReplyTo(), kept);
        }
        return emailService.sendHtmlEmail(r.getEmail(), subject, plainLogSource(opts.getSource()), body,
                request.getInstituteId(), opts.getFromEmail(), opts.getFromName(), emailType,
                null, null, cc, ccMode, billingClass, emailLogMeta, null, kept);
    }

    private static Map<String, byte[]> decoded(List<UnifiedSendRequest.Attachment> attachments) {
        Map<String, byte[]> files = new HashMap<>();
        for (UnifiedSendRequest.Attachment att : attachments) {
            if (att.getFilename() != null && att.getContentBase64() != null) {
                files.put(att.getFilename(), java.util.Base64.getDecoder().decode(att.getContentBase64()));
            }
        }
        return files;
    }

    // ==================== Push Notification (wired) ====================

    private UnifiedSendResponse sendPush(UnifiedSendRequest request) {
        List<String> userIds = request.getRecipients().stream()
                .map(UnifiedSendRequest.Recipient::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        if (userIds.isEmpty()) {
            return UnifiedSendResponse.builder()
                    .total(0).accepted(0).failed(0)
                    .status("COMPLETED").results(List.of()).build();
        }

        UnifiedSendRequest.SendOptions opts = request.getOptions() != null
                ? request.getOptions()
                : UnifiedSendRequest.SendOptions.builder().build();

        String title = opts.getPushTitle() != null ? opts.getPushTitle() : "Notification";
        String body = opts.getPushBody() != null ? opts.getPushBody() : "";
        Map<String, String> data = opts.getPushData() != null ? opts.getPushData() : Map.of();

        try {
            return pushResponse(userIds.size(), pushNotificationService.sendNotificationToUsers(
                    request.getInstituteId(), userIds, title, body, data));
        } catch (Exception e) {
            log.error("Push notification failed for institute {}: {}",
                    request.getInstituteId(), e.getMessage(), e);
            return UnifiedSendResponse.builder()
                    .total(userIds.size()).accepted(0).failed(userIds.size())
                    .status("FAILED").build();
        }
    }

    /** "accepted" counts people whose push went out or is waiting for quiet hours to end. */
    private static UnifiedSendResponse pushResponse(int total, Map<PushOutcome, Integer> outcomes) {
        int accepted = 0;
        List<UnifiedSendResponse.RecipientResult> results = new ArrayList<>();
        for (Map.Entry<PushOutcome, Integer> e : outcomes.entrySet()) {
            if (e.getKey().accepted()) {
                accepted += e.getValue();
            }
            for (int i = 0; i < e.getValue(); i++) {
                results.add(UnifiedSendResponse.RecipientResult.builder()
                        .success(e.getKey().accepted()).status(e.getKey().name()).error(e.getKey().reason).build());
            }
        }
        return UnifiedSendResponse.builder()
                .total(total).accepted(accepted).failed(total - accepted)
                .status("COMPLETED").results(results).build();
    }

    // ==================== System Alert (wired) ====================

    private UnifiedSendResponse sendSystemAlert(UnifiedSendRequest request) {
        UnifiedSendRequest.SendOptions opts = request.getOptions() != null
                ? request.getOptions()
                : UnifiedSendRequest.SendOptions.builder().build();

        String title = opts.getPushTitle() != null ? opts.getPushTitle() : "Alert";
        String body = opts.getPushBody() != null ? opts.getPushBody() : "";

        // System alerts use push infrastructure with SYSTEM_ALERT data flag
        List<String> userIds = request.getRecipients().stream()
                .map(UnifiedSendRequest.Recipient::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        if (userIds.isEmpty()) {
            return UnifiedSendResponse.builder()
                    .total(0).accepted(0).failed(0)
                    .status("COMPLETED").results(List.of()).build();
        }

        try {
            Map<String, String> alertData = new HashMap<>(
                    opts.getPushData() != null ? opts.getPushData() : Map.of());
            alertData.put("type", "SYSTEM_ALERT");

            return pushResponse(userIds.size(), pushNotificationService.sendNotificationToUsers(
                    request.getInstituteId(), userIds, title, body, alertData));
        } catch (Exception e) {
            log.error("System alert failed for institute {}: {}",
                    request.getInstituteId(), e.getMessage(), e);
            return UnifiedSendResponse.builder()
                    .total(userIds.size()).accepted(0).failed(userIds.size())
                    .status("FAILED").build();
        }
    }

    // ==================== Async Batch (delegates to BatchProcessorService) ====================

    private UnifiedSendResponse queueForAsync(UnifiedSendRequest request) {
        String batchId = UUID.randomUUID().toString();

        try {
            if (!hasLearners(request) && BatchProcessorService.isPacedEmail(request.getChannel(),
                    request.getOptions() != null ? request.getOptions().getSource() : null)) {
                request.setRecipients(dedupeEmailRecipients(request.getRecipients()));
            }
            int total = recipientCount(request);
            SendBatch batch = SendBatch.builder()
                    .id(batchId)
                    .instituteId(request.getInstituteId())
                    .channel(request.getChannel().toUpperCase())
                    .templateName(request.getTemplateName())
                    .totalRecipients(total)
                    .sentCount(0).failedCount(0)
                    .status("QUEUED")
                    .requestPayload(objectMapper.writeValueAsString(request))
                    .source(request.getOptions() != null ? request.getOptions().getSource() : null)
                    .sourceId(request.getOptions() != null ? request.getOptions().getSourceId() : null)
                    .build();

            sendBatchRepository.save(batch);

            // Async via separate bean — Spring proxy works correctly
            batchProcessorService.processAsyncBatch(batchId);

            return UnifiedSendResponse.builder()
                    .batchId(batchId)
                    .total(total)
                    .accepted(total)
                    .failed(0)
                    .status("PROCESSING")
                    .build();

        } catch (Exception e) {
            log.error("Failed to queue batch: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to queue batch: " + e.getMessage());
        }
    }

    /**
     * Drops only an exact repeat: same address, ignoring case, and same personalisation. Siblings
     * often share one address and each must get their own mail, so a different message is never
     * dropped. A recipient with no address or with attachments is always kept.
     */
    static List<UnifiedSendRequest.Recipient> dedupeEmailRecipients(List<UnifiedSendRequest.Recipient> recipients) {
        Set<String> seen = new HashSet<>();
        List<UnifiedSendRequest.Recipient> unique = new ArrayList<>(recipients.size());
        for (UnifiedSendRequest.Recipient recipient : recipients) {
            String email = recipient.getEmail();
            boolean alwaysKeep = email == null || email.isBlank()
                    || (recipient.getAttachments() != null && !recipient.getAttachments().isEmpty());
            Map<String, String> variables = recipient.getVariables() != null ? recipient.getVariables() : Map.of();
            String key = (email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT)) + "|" + new TreeMap<>(variables);
            if (alwaysKeep || seen.add(key)) {
                unique.add(recipient);
            }
        }
        return unique;
    }

    /**
     * A bulk commercial send carries the unsubscribe footer by going out as promotional, but only
     * when that resolves to the same sender. Otherwise the admin's chosen address would silently
     * change, or an unverified promotional sender would drop the mail to the platform default.
     */
    static String bulkEmailType(String requestedType, boolean commercialBulk, String promotionalFrom, String utilityFrom) {
        String type = requestedType != null ? requestedType : "UTILITY_EMAIL";
        return commercialBulk && "UTILITY_EMAIL".equalsIgnoreCase(type)
                && promotionalFrom != null && promotionalFrom.equals(utilityFrom)
                ? "PROMOTIONAL_EMAIL" : type;
    }

    /**
     * The sender for a single kind of email: the one named on the request, else the one the
     * institute assigned to this kind of message, else the main one.
     *
     * <p>Receipts and login mail must arrive at once and reach everyone, so for those an assigned
     * sender with a daily limit, a weekend pause or an unsubscribe list is ignored.
     */
    private String chosenEmailType(UnifiedSendRequest request, UnifiedSendRequest.SendOptions opts,
            EmailBillingClass billingClass) {
        String requested = opts.getEmailType() != null ? opts.getEmailType() : "UTILITY_EMAIL";
        String instituteId = request.getInstituteId();
        if (!"UTILITY_EMAIL".equalsIgnoreCase(requested) && !"TRANSACTIONAL".equalsIgnoreCase(requested)) {
            return requested;
        }
        String assigned = emailCcResolver.resolveSender(instituteId, opts.getSource());
        if (assigned == null || "UTILITY_EMAIL".equals(assigned)) {
            return requested;
        }
        // Some callers spell out the main sender's address. Any other address was picked on purpose.
        String named = opts.getFromEmail();
        if (named != null && !named.isBlank()
                && !bareAddress(named).equalsIgnoreCase(
                        bareAddress(emailService.resolveFromEmailAddress(instituteId, "UTILITY_EMAIL")))) {
            return requested;
        }
        if (billingClass == EmailBillingClass.FREE || billingClass == EmailBillingClass.ESSENTIAL) {
            var status = emailService.sendingStatus(instituteId, assigned);
            if (status.getMaxPerDay() > 0 || status.isRampEnabled() || status.isSkipWeekends()
                    || status.isUnsubscribeFooter()) {
                log.warn("Sender {} is limited, so {} goes from the main sender of institute {}",
                        assigned, opts.getSource(), instituteId);
                return requested;
            }
        }
        opts.setFromEmail(null);
        return assigned;
    }

    /** "Name &lt;a@b.com&gt;" or "a@b.com" → "a@b.com". */
    static String bareAddress(String from) {
        if (from == null) return "";
        int open = from.indexOf('<');
        int close = from.indexOf('>', open + 1);
        return (open >= 0 && close > open ? from.substring(open + 1, close) : from).trim();
    }

    private static final java.util.regex.Pattern UNRESOLVED = java.util.regex.Pattern.compile("\\{\\{\\s*[\\w.\\-]+\\s*\\}\\}");

    /** Remove any {{placeholder}} left after substitution, tidying "Hi {{x}}," → "Hi,". */
    static String scrubUnresolved(String text) {
        if (text == null || text.indexOf("{{") < 0) return text;
        String out = UNRESOLVED.matcher(text).replaceAll("");
        return out.replaceAll("(?i)(\\b(hi|hello|hey|dear)) ,", "$1,").replaceAll("  +", " ");
    }

    /** Institute that owns the batch, for the caller check on its status endpoint. */
    public String getBatchInstituteId(String batchId) {
        return sendBatchRepository.findById(batchId)
                .map(SendBatch::getInstituteId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "BATCH_NOT_FOUND"));
    }

    public UnifiedSendResponse getBatchStatus(String batchId) {
        SendBatch batch = sendBatchRepository.findById(batchId)
                .orElseThrow(() -> new RuntimeException("Batch not found: " + batchId));

        return UnifiedSendResponse.builder()
                .batchId(batch.getId())
                .total(batch.getTotalRecipients())
                .accepted(batch.getSentCount())
                .failed(batch.getFailedCount())
                // A paced email batch can wait on its lane, or pause at the daily bulk limit. Callers
                // poll while PROCESSING and treat anything else as final, so both must read as running.
                .status("QUEUED".equals(batch.getStatus()) || "WAITING".equals(batch.getStatus())
                        ? "PROCESSING" : batch.getStatus())
                .build();
    }

    /**
     * The provider's verdict on messages this caller already sent, keyed by wamid.
     * <p>
     * The send response deliberately cannot answer this: it returns the moment the provider accepts
     * the message, and acceptance is not delivery — an accepted WhatsApp message is regularly
     * rejected a second later (131042 payment issue, 131049 marketing cap, 131026 undeliverable).
     * Every id that has no verdict yet comes back PENDING rather than being omitted, so a caller
     * polling this can tell "still waiting" apart from "never sent".
     */
    public List<DeliveryStatusDTO> getDeliveryStatus(List<String> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return List.of();
        }

        Map<String, NotificationLogRepository.DeliveryStatusRow> byId = new HashMap<>();
        for (NotificationLogRepository.DeliveryStatusRow row :
                notificationLogRepository.findDeliveryStatusByProviderMessageIds(
                        messageIds.toArray(new String[0]))) {
            byId.put(row.getMessageId(), row);
        }

        List<DeliveryStatusDTO> statuses = new ArrayList<>(messageIds.size());
        for (String messageId : messageIds) {
            NotificationLogRepository.DeliveryStatusRow row = byId.get(messageId);
            String status = (row != null && row.getDeliveryStatus() != null)
                    ? row.getDeliveryStatus() : "PENDING";
            statuses.add(DeliveryStatusDTO.builder()
                    .messageId(messageId)
                    .status(status)
                    .errorCode(row != null ? row.getErrorCode() : null)
                    .errorMessage(row != null ? row.getErrorMessage() : null)
                    .reportedAt(row != null && row.getReportedAt() != null
                            ? row.getReportedAt().toInstant() : null)
                    // READ and FAILED are terminal. DELIVERED can still become READ, so a caller
                    // that stops polling on DELIVERED simply stops early — it is never shown a
                    // verdict that later turns out to be wrong.
                    .settled("FAILED".equals(status) || "READ".equals(status))
                    .build());
        }
        return statuses;
    }

    public List<SendBatchSummaryDTO> listBatches(String instituteId, int limit) {
        return sendBatchRepository.findByInstituteIdOrderByCreatedAtDesc(instituteId).stream()
                .limit(limit)
                .map(b -> SendBatchSummaryDTO.builder()
                        .id(b.getId())
                        .channel(b.getChannel())
                        .templateName(b.getTemplateName())
                        .totalRecipients(b.getTotalRecipients())
                        .sentCount(b.getSentCount())
                        .failedCount(b.getFailedCount())
                        .status(b.getStatus())
                        .source(b.getSource())
                        .createdAt(b.getCreatedAt())
                        .completedAt(b.getCompletedAt())
                        .build())
                .collect(Collectors.toList());
    }

    // ==================== Phase 3: Named → Positional Variable Resolution ====================

    /**
     * The stored copy of the WhatsApp template being sent, if we have one. Empty when the caller
     * gave no name, or the template was never synced/created here — a send still goes out then,
     * exactly as the caller shaped it.
     */
    private Optional<NotificationTemplate> findWhatsAppTemplate(
            String instituteId, String templateName, String language) {
        if (templateName == null || instituteId == null) return Optional.empty();
        try {
            return notificationTemplateRepository
                    .findByInstituteIdAndNameAndLanguage(instituteId, templateName, language);
        } catch (Exception e) {
            log.warn("Failed to load template {} for institute {}: {}", templateName, instituteId, e.getMessage());
            return Optional.empty();
        }
    }

    /** The copy of the template held by a further WhatsApp number. */
    private Optional<NotificationTemplate> findWhatsAppTemplateOnNumber(
            String instituteId, String templateName, String language, String senderChannelId) {
        if (templateName == null || instituteId == null) return Optional.empty();
        try {
            return notificationTemplateRepository.findFirstByInstituteIdAndNameAndLanguageAndSenderChannelId(
                    instituteId, templateName, language, senderChannelId);
        } catch (Exception e) {
            log.warn("Failed to load template {} of number {} for institute {}: {}",
                    templateName, senderChannelId, instituteId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The template's one approved version, whatever its language. Empty when there is none, or when
     * it is approved in several languages: which of them the person should get is not ours to guess.
     * Templates synced from WATI carry no language and are left out.
     */
    private Optional<NotificationTemplate> findOnlyApprovedWhatsAppTemplate(
            String instituteId, String templateName, String senderChannelId) {
        if (templateName == null || instituteId == null) return Optional.empty();
        try {
            List<NotificationTemplate> approved = notificationTemplateRepository
                    .findByInstituteIdAndName(instituteId, templateName).stream()
                    // The chosen number's copies, or the default number's (no number).
                    .filter(t -> java.util.Objects.equals(t.getSenderChannelId(), senderChannelId))
                    .filter(t -> "APPROVED".equals(t.getStatus()))
                    .filter(t -> !"EMAIL".equalsIgnoreCase(t.getChannelType()))
                    .filter(t -> t.getLanguage() != null && !t.getLanguage().isBlank())
                    .toList();
            return approved.size() == 1 ? Optional.of(approved.get(0)) : Optional.empty();
        } catch (Exception e) {
            log.warn("Failed to look up the languages of template {} for institute {}: {}",
                    templateName, instituteId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * The template's header kind in the form the provider payload uses ("image" / "video" /
     * "document"), or null for TEXT / NONE headers, which need no file.
     */
    static String mediaHeaderType(NotificationTemplate template) {
        String raw = template.getHeaderType();
        if (raw == null) return null;
        switch (raw.trim().toUpperCase()) {
            case "IMAGE": return "image";
            case "VIDEO": return "video";
            case "DOCUMENT": return "document";
            default: return null;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * The template's saved sample only qualifies as a header fallback when it is something the
     * provider can actually fetch. A few draft rows hold pasted HTML in that column; handing that
     * to Meta as a "link" would just swap one rejection for another.
     */
    private static String httpUrlOrNull(String value) {
        String url = blankToNull(value);
        if (url == null) return null;
        String lower = url.toLowerCase();
        return lower.startsWith("https://") || lower.startsWith("http://") ? url : null;
    }

    /**
     * Builds the mapping variable name → positional index from the stored template.
     *
     * Example: bodyText = "Hello {{1}}, welcome to {{2}}"
     * bodySampleValues = '["name", "course"]' (JSON array)
     * Result: {"name" → 1, "course" → 2}
     *
     * If template not found or has no sample values, returns empty map
     * and variables pass through as-is (backward compatible).
     */
    private Map<String, Integer> resolveTemplateVariablePositions(Optional<NotificationTemplate> templateOpt) {
        if (templateOpt.isEmpty()) return Map.of();

        NotificationTemplate template = templateOpt.get();
        String templateName = template.getName();

        try {
            // Prefer bodyVariableNames (semantic: ["name", "course"])
            // Fall back to bodySampleValues (example values: ["Shreyash", "Math 101"])
            String namesJson = template.getBodyVariableNames();
            if (namesJson == null || namesJson.isBlank()) {
                namesJson = template.getBodySampleValues();
            }

            if (namesJson == null || namesJson.isBlank()) {
                return Map.of();
            }

            String[] sampleNames = objectMapper.readValue(namesJson, String[].class);

            Map<String, Integer> mapping = new HashMap<>();
            for (int i = 0; i < sampleNames.length; i++) {
                String cleanName = sampleNames[i].trim().toLowerCase()
                        .replaceAll("[^a-z0-9_]", "_");
                mapping.put(cleanName, i + 1); // WhatsApp is 1-indexed
                // Also map the original name
                mapping.put(sampleNames[i].trim(), i + 1);
            }

            log.debug("Resolved template variable mapping for {}: {}", templateName, mapping);
            return mapping;

        } catch (Exception e) {
            log.warn("Failed to resolve template variables for {}: {}", templateName, e.getMessage());
            return Map.of();
        }
    }

    // ==================== Helpers ====================

    private void validateRequest(UnifiedSendRequest request) {
        if (request.getInstituteId() == null || request.getInstituteId().isEmpty()) {
            throw new IllegalArgumentException("instituteId is required");
        }
        if (request.getChannel() == null || request.getChannel().isEmpty()) {
            throw new IllegalArgumentException("channel is required");
        }
        if (hasLearners(request)) {
            validateLearners(request);
            return;
        }
        if (request.getRecipients() == null || request.getRecipients().isEmpty()) {
            throw new IllegalArgumentException("At least one recipient is required");
        }
    }

    /**
     * Learners by id are for one admin bulk email: email only, no listed recipients beside them, at
     * most {@link #MAX_LEARNERS_PER_REQUEST} per request. Repeated and blank ids are dropped.
     */
    private void validateLearners(UnifiedSendRequest request) {
        if (!"EMAIL".equalsIgnoreCase(request.getChannel())) {
            throw new IllegalArgumentException("learners can only be emailed");
        }
        String source = request.getOptions() != null ? request.getOptions().getSource() : null;
        if (!BulkEmailLanes.isBlast(source)) {
            throw new IllegalArgumentException("learners are for a bulk email (options.source)");
        }
        if (request.getRecipients() != null && !request.getRecipients().isEmpty()) {
            throw new IllegalArgumentException("Give either recipients or learners, not both");
        }
        List<String> ids = request.getLearners().getUserIds() == null ? List.of()
                : request.getLearners().getUserIds().stream()
                        .filter(id -> id != null && !id.isBlank())
                        .distinct()
                        .toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("At least one recipient is required");
        }
        if (ids.size() > MAX_LEARNERS_PER_REQUEST) {
            throw new IllegalArgumentException("At most " + MAX_LEARNERS_PER_REQUEST
                    + " learners per request; send the rest as more parts with the same sourceId");
        }
        request.getLearners().setUserIds(new ArrayList<>(ids));
    }

    private String sanitizePhone(String phone) {
        if (phone == null) return null;
        return phone.replaceAll("[^0-9]", "");
    }

    /** True when this number replied STOP to the institute. A lookup failure never blocks a send. */
    private boolean isPhoneOptedOut(String instituteId, String phone) {
        if (whatsAppOptOutStore == null || instituteId == null || phone == null || phone.isEmpty()) return false;
        try {
            return whatsAppOptOutStore.isOptedOut(instituteId, phone);
        } catch (Exception e) {
            log.warn("WhatsApp opt-out lookup failed for institute {}: {}", instituteId, e.getMessage());
            return false;
        }
    }
}
