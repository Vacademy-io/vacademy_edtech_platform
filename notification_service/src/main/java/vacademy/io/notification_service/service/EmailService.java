package vacademy.io.notification_service.service;

import vacademy.io.notification_service.features.email_otp.service.OtpBrand;
import vacademy.io.notification_service.features.email_otp.service.OtpEmailBody;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.notification_service.constants.NotificationConstants;
import vacademy.io.notification_service.dto.PlatformEmailRequest;
import vacademy.io.notification_service.features.announcements.dto.EmailConfigDTO;
import vacademy.io.notification_service.features.announcements.service.EmailConfigurationService;
import vacademy.io.notification_service.features.announcements.service.InstituteAnnouncementSettingsService;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.common.logging.SentryLogger;
import vacademy.io.notification_service.features.bounced_emails.service.BouncedEmailService;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.util.EmailDomainBlocklistUtil;
import vacademy.io.notification_service.util.LogMask;

import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.time.LocalDateTime;
import vacademy.io.notification_service.features.credential_text.CredentialMailText;
import vacademy.io.notification_service.features.credential_text.KeptText;
import vacademy.io.notification_service.features.email_billing.BlockedEmailStore;
import vacademy.io.notification_service.features.email_billing.EmailBillingClass;
import vacademy.io.notification_service.features.email_billing.EmailBillingClassifier;
import vacademy.io.notification_service.features.email_billing.EmailBillingGate;
import vacademy.io.notification_service.features.email_billing.EmailUnits;
import vacademy.io.notification_service.features.email_billing.EmailUsageStore;
import vacademy.io.notification_service.features.email_sending_controls.dto.EmailSendingStatusDTO;
import vacademy.io.notification_service.features.email_sending_controls.entity.DeferredEmail;
import vacademy.io.notification_service.features.email_sending_controls.service.DeferredEmailService;
import vacademy.io.notification_service.features.email_sending_controls.service.EmailDailyQuotaService;
import vacademy.io.notification_service.features.email_sending_controls.service.EmailUnsubscribeService;
import vacademy.io.notification_service.features.email_sending_controls.service.SenderPolicy;
import vacademy.io.notification_service.features.email_sending_controls.service.UnsubscribeMailer;
import vacademy.io.notification_service.features.notification_log.service.NotificationLogAttachmentStore;

@Service
public class EmailService {

    private static final Logger logger = LoggerFactory.getLogger(EmailService.class);
    /** SES message tag naming the message an event belongs to; see {@link #stampMessageRef}. */
    public static final String SES_TAG_MESSAGE_REF = "vacademy_message_ref";
    private final JavaMailSender mailSender;
    private final EmailDispatcher emailDispatcher;
    @Value("${app.ses.sender.email}")
    private String from;

    // Dedicated SES SMTP credentials used to send from institute-verified custom senders.
    // A verified sender stores placeholder SMTP creds (SMTP_USERNAME/SMTP_PASSWORD); rather than
    // baking real credentials into each institute's settings (which the settings API would expose),
    // the send is routed through THIS account — the same AWS account/region where custom identities
    // are verified. Sourced from env only. Empty username => feature off, behaviour unchanged.
    @Value("${app.ses.sender.smtp.host:${spring.mail.host:}}")
    private String verifiedSenderSmtpHost;
    @Value("${app.ses.sender.smtp.port:${spring.mail.port:2587}}")
    private int verifiedSenderSmtpPort;
    @Value("${app.ses.sender.smtp.username:}")
    private String verifiedSenderSmtpUsername;
    @Value("${app.ses.sender.smtp.password:}")
    private String verifiedSenderSmtpPassword;

    private static final String DEFAULT_SENDER_HOSTS = "email-smtp.*.amazonaws.com";
    private SenderHosts senderHosts = new SenderHosts(DEFAULT_SENDER_HOSTS);

    @Value("${app.mail.sender-hosts:" + DEFAULT_SENDER_HOSTS + "}")
    void setSenderHosts(String hosts) {
        this.senderHosts = new SenderHosts(hosts);
    }

    /** What the log row of a confidential mail holds instead of its text. */
    public static final String CONFIDENTIAL_NOTE =
            "<p>This email contained login details. Its text is not kept.</p>";

    @Value("${ses.configuration.set}")
    private String sesConfigurationSet;

    @Value("${aws.sqs.enabled}")
    private boolean awsSqsEnabled;

    private final InstituteInternalService internalService;
    private final EmailConfigurationService emailConfigurationService;
    private final ObjectMapper objectMapper;
    private final InstituteAnnouncementSettingsService instituteAnnouncementSettingsService;
    private final BouncedEmailService bouncedEmailService;
    private final NotificationLogRepository notificationLogRepository;
    // Sending controls: per-sender daily cap (+ overflow queue) and recipient opt-outs.
    private final EmailDailyQuotaService emailDailyQuotaService;
    private final DeferredEmailService deferredEmailService;
    private final EmailUnsubscribeService emailUnsubscribeService;
    private final UnsubscribeMailer unsubscribeMailer;
    // Email billing: the gate stops BILLABLE mail once the institute is out of free allowance and
    // credits, the usage store counts every send. Both are no-ops until switched on.
    private final EmailBillingGate emailBillingGate;
    private final EmailUsageStore emailUsageStore;
    private final BlockedEmailStore blockedEmailStore;

    @Autowired
    public EmailService(JavaMailSender mailSender, InstituteInternalService internalService,
            ObjectMapper objectMapper, EmailDispatcher emailDispatcher,
            InstituteAnnouncementSettingsService instituteAnnouncementSettingsService,
            EmailConfigurationService emailConfigurationService,
            BouncedEmailService bouncedEmailService,
            NotificationLogRepository notificationLogRepository,
            EmailDailyQuotaService emailDailyQuotaService,
            DeferredEmailService deferredEmailService,
            EmailUnsubscribeService emailUnsubscribeService,
            UnsubscribeMailer unsubscribeMailer,
            EmailBillingGate emailBillingGate,
            EmailUsageStore emailUsageStore,
            BlockedEmailStore blockedEmailStore) {
        this.emailBillingGate = emailBillingGate;
        this.emailUsageStore = emailUsageStore;
        this.blockedEmailStore = blockedEmailStore;
        this.emailDailyQuotaService = emailDailyQuotaService;
        this.deferredEmailService = deferredEmailService;
        this.emailUnsubscribeService = emailUnsubscribeService;
        this.unsubscribeMailer = unsubscribeMailer;
        this.mailSender = mailSender;
        this.internalService = internalService;
        this.objectMapper = objectMapper;
        this.emailDispatcher = emailDispatcher;
        this.instituteAnnouncementSettingsService = instituteAnnouncementSettingsService;
        this.emailConfigurationService = emailConfigurationService;
        this.bouncedEmailService = bouncedEmailService;
        this.notificationLogRepository = notificationLogRepository;
    }

    // Optional (unit tests build this class without it): adds login codes to learner links.
    private vacademy.io.notification_service.features.login_link.LoginLinkStamper loginLinkStamper;

    @Autowired(required = false)
    public void setLoginLinkStamper(vacademy.io.notification_service.features.login_link.LoginLinkStamper stamper) {
        this.loginLinkStamper = stamper;
    }

    private String stampLoginLinks(String instituteId, String body) {
        return loginLinkStamper == null ? body : loginLinkStamper.stampText(instituteId, body, "email");
    }

    /**
     * Keeps the files of every email sent with attachments, so the student timeline can resend
     * them. Setter-injected and optional: without it (unit tests) attachments are simply not kept.
     */
    private NotificationLogAttachmentStore attachmentStore;

    @Autowired(required = false)
    public void setAttachmentStore(NotificationLogAttachmentStore attachmentStore) {
        this.attachmentStore = attachmentStore;
    }

    /** D1: the Reply-To of engine emails; optional (unit tests build this class without it). */
    private EngineReplyAddress engineReplyAddress;

    @Autowired(required = false)
    public void setEngineReplyAddress(EngineReplyAddress engineReplyAddress) {
        this.engineReplyAddress = engineReplyAddress;
    }

    /**
     * D1: an engine email (outreach or an answer) gets a Reply-To on our SES-inbound reply domain, so the
     * person's reply reaches us whatever mail host the institute's own domain uses. The From is unchanged.
     */
    void applyEngineReplyTo(MimeMessage message, String service, String instituteId) throws MessagingException {
        if (engineReplyAddress == null || !ENGINE_SOURCE.equals(service)) return;
        String replyTo = engineReplyAddress.forInstitute(instituteId);
        if (replyTo != null) message.setReplyTo(new InternetAddress[]{new InternetAddress(replyTo)});
    }

    /** What the history keeps of a mail that has waited and tells a person their password. */
    private CredentialMailText credentialMailText = CredentialMailText.keeping();

    @Autowired(required = false)
    public void setCredentialMailText(CredentialMailText credentialMailText) {
        this.credentialMailText = credentialMailText;
    }

    /**
     * Check if an email should be blocked from sending.
     * Checks both domain blocklist and bounced email blocklist.
     * 
     * @param email The email address to check
     * @return true if the email should be blocked, false otherwise
     */
    private boolean isEmailBlocked(String email) {
        // A reserved .invalid address has no mailbox (an account known only by phone). Its
        // address is not logged: one count line per skipped recipient.
        if (EmailDomainBlocklistUtil.isReservedUndeliverable(email)) {
            logger.info("Email blocked - 1 recipient under the reserved .invalid domain skipped");
            return true;
        }
        // Check domain blocklist first (faster, static check)
        if (EmailDomainBlocklistUtil.isEmailDomainBlocked(email)) {
            logger.info("Email blocked - domain is in blocklist: {}", LogMask.email(email));
            return true;
        }
        
        // Check bounced email blocklist (database check with caching)
        if (bouncedEmailService.isEmailBlocked(email)) {
            logger.info("Email blocked - previously bounced: {}", LogMask.email(email));
            return true;
        }

        return false;
    }

    /**
     * Attach copy recipients (CC/BCC) to an outgoing message. Shared by every send path that
     * supports copies.
     *
     * <p>Each address is run through {@link #isEmailBlocked} exactly like the primary recipient:
     * a bounced or blocklisted staff address must never be re-mailed, or it silently degrades the
     * SES reputation of EVERY send that carries the copy.
     *
     * <p>Defaults to BCC. Copies are typically internal staff (accounts@, admissions@) and putting
     * them in a visible CC exposes internal addresses on a learner-facing receipt — callers must
     * opt in to "CC" deliberately.
     *
     * <p>Never throws: a malformed configured address degrades to "no copies" rather than failing
     * the primary send, which would turn a settings typo into an enrollment/payment email outage.
     */
    private void applyCopyRecipients(MimeMessage message, List<String> cc, String ccMode) {
        if (cc == null || cc.isEmpty()) {
            return;
        }
        try {
            List<String> clean = cc.stream()
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .distinct()
                    .filter(address -> !isEmailBlocked(address))
                    .toList();
            if (clean.isEmpty()) {
                return;
            }
            Message.RecipientType type = "CC".equalsIgnoreCase(ccMode)
                    ? Message.RecipientType.CC
                    : Message.RecipientType.BCC;
            message.setRecipients(type, InternetAddress.parse(String.join(",", clean)));
            logger.info("Attached {} copy recipient(s) as {}", clean.size(), type);
        } catch (Exception e) {
            logger.warn("Failed to attach copy recipients {} — sending without copies: {}", cc, e.getMessage());
        }
    }

    /**
     * Save email notification log to database.
     * This is required for bounce event processing to link bounce events back to original emails.
     * 
     * @param to Recipient email address
     * @param subject Email subject
     * @param body Email body/content
     * @param source Source of the email (e.g., "EMAIL_SERVICE", "OTP_SERVICE")
     * @param sourceId Optional source ID
     * @param userId Optional user ID
     */
    private void saveEmailNotificationLog(String to, String subject, String body, String source, String sourceId, String userId, String fromEmail) {
        saveEmailNotificationLog(to, subject, body, source, sourceId, userId, fromEmail, null);
    }

    private void saveEmailNotificationLog(String to, String subject, String body, String source, String sourceId, String userId, String fromEmail, String instituteId) {
        saveEmailNotificationLog(to, subject, body, source, sourceId, userId, fromEmail, instituteId, null);
    }

    private void saveEmailNotificationLog(String to, String subject, String body, String source, String sourceId, String userId, String fromEmail, String instituteId, String correlationId) {
        saveEmailNotificationLog(to, subject, body, source, sourceId, userId, fromEmail, instituteId, correlationId, null);
    }

    /** @return the new log row's id, or null when it could not be saved. */
    private String saveEmailNotificationLog(String to, String subject, String body, String source, String sourceId, String userId, String fromEmail, String instituteId, String correlationId, Map<String, String> logMeta) {
        try {
            NotificationLog notificationLog = new NotificationLog();
            notificationLog.setId(UUID.randomUUID().toString());
            notificationLog.setNotificationType("EMAIL");
            notificationLog.setChannelId(to); // Email address (recipient — institute's counterparty)
            notificationLog.setBody(body != null ? body : subject); // Use body if available, otherwise subject
            notificationLog.setSource(source != null ? source : "EMAIL_SERVICE");
            notificationLog.setSourceId(sourceId);
            notificationLog.setUserId(userId);
            // Institute-side address (the sender). Mirrors how WhatsApp uses sender_business_channel_id
            // for the institute's WA business number — lets us scope inbox/stats by institute.
            // Normalize "Display Name <email>" → email so it matches the address list returned by
            // EmailConfigurationService.getInstituteConfiguredFromAddresses (which also extracts).
            String normalizedFrom = normalizeFromAddress(fromEmail);
            if (normalizedFrom != null) {
                notificationLog.setSenderBusinessChannelId(normalizedFrom);
            }
            if (instituteId != null && !instituteId.isBlank()) {
                notificationLog.setInstituteId(instituteId);
            }
            // Caller correlation key (e.g. Engagement Engine action id). sourceId stays the
            // JavaMail Message-ID — inbound reply linking joins on it and must not be displaced.
            notificationLog.setCorrelationId(correlationId);
            // Body holds the HTML, so the subject line would otherwise be lost. The inbox and
            // timeline read it back from message_payload ({"subject": ...}); INBOUND_EMAIL rows use
            // the same key in their richer payload, so one reader covers both.
            // Template name and sender (logMeta) ride in the same JSON, for the student timeline.
            String payload = logPayload(objectMapper, subject, logMeta);
            if (payload != null) {
                notificationLog.setMessagePayload(payload);
            }
            notificationLog.setNotificationDate(Instant.now());

            // The id must come from the entity save() returns. NotificationLog.id is @UuidGenerator,
            // so the id set above is replaced when save() merges the entity, and the row is written
            // under a new one. Returning the id set above handed the attachment store a log id that
            // does not exist (notification_log_attachment foreign key violation).
            NotificationLog saved = notificationLogRepository.save(notificationLog);
            String savedId = saved != null ? saved.getId() : null;
            logger.debug("Saved email notification log for: {} with ID: {}", to, savedId);
            return savedId;
        } catch (Exception e) {
            // Log error but don't fail email sending if log save fails
            logger.error("Failed to save email notification log for: {} - Error: {}", to, e.getMessage(), e);
            return null;
        }
    }

    /**
     * Key under which the subject is stored in {@code message_payload} for outbound EMAIL rows —
     * and the key INBOUND_EMAIL rows use in their richer payload. The inbox reader
     * (EmailInboxService / EmailThreadMerger) looks the subject up by this constant.
     */
    public static final String SUBJECT_PAYLOAD_KEY = "subject";

    /** Key under which an outbound EMAIL row stores the name of the template it was built from. */
    public static final String TEMPLATE_NAME_PAYLOAD_KEY = "templateName";

    /** {@code {"subject": ...}} JSON for a non-blank subject; null when there is nothing to store. */
    static String subjectPayload(ObjectMapper objectMapper, String subject) {
        return logPayload(objectMapper, subject, null);
    }

    /**
     * The subject plus the caller's extra keys (templateName, originType / originId / originName),
     * skipping blank values. The subject key cannot be overridden from logMeta. Null when nothing
     * is left to store.
     */
    static String logPayload(ObjectMapper objectMapper, String subject, Map<String, String> logMeta) {
        Map<String, String> payload = new java.util.LinkedHashMap<>();
        if (subject != null && !subject.isBlank()) payload.put(SUBJECT_PAYLOAD_KEY, subject);
        if (logMeta != null) {
            logMeta.forEach((key, value) -> {
                if (key != null && !SUBJECT_PAYLOAD_KEY.equals(key) && value != null && !value.isBlank()) {
                    payload.put(key, value);
                }
            });
        }
        if (payload.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            logger.debug("Could not serialise email log payload: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Extracts the bare email address from a possibly-formatted "From" value.
     * Returns lowercased, trimmed email for {@code "support@x.com"}, {@code "Display Name <support@x.com>"},
     * or {@code "  Support <SUPPORT@X.com>  "}. Returns null for null/blank input.
     *
     * Public so AnnouncementDeliveryService and other write paths apply the same normalization.
     */
    /** The display name in a "Name <addr>" from-string, or null when there is none. */
    static String displayNameOf(String raw) {
        if (raw == null) return null;
        int lt = raw.indexOf('<');
        if (lt <= 0) return null;
        String name = raw.substring(0, lt).trim().replaceAll("^\"|\"$", "");
        return name.isEmpty() ? null : name;
    }

    public static String normalizeFromAddress(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        int lt = s.indexOf('<');
        int gt = s.lastIndexOf('>');
        if (lt >= 0 && gt > lt) {
            String inner = s.substring(lt + 1, gt).trim();
            if (!inner.isEmpty()) return inner.toLowerCase();
        }
        return s.toLowerCase();
    }

    /**
     * The display name to put on the From header. An explicit {@code customFromName} wins. A caller
     * that passes only a bare {@code customFromEmail} (the inbox reply path sends the address with no
     * name) still gets the name stored in the config's "Name <addr>" from-string when that address IS
     * the configured sender — otherwise mail clients show the local-part ("neeraj") as the sender.
     * A formatted custom address ("X <a@b>") is left alone; InternetAddress parses its own name.
     */
    static String resolveFromName(String customFromEmail, String customFromName, String configuredFrom) {
        if (customFromName != null && !customFromName.trim().isEmpty()) {
            return customFromName;
        }
        if (customFromEmail == null || customFromEmail.indexOf('<') >= 0) {
            return null;
        }
        String custom = normalizeFromAddress(customFromEmail);
        if (custom == null || !custom.equals(normalizeFromAddress(configuredFrom))) {
            return null;
        }
        return displayNameOf(configuredFrom);
    }

    /**
     * Builds a mail sender from the dedicated verified-sender SES SMTP credentials (env-provided).
     * Lets an institute send from its SES-verified custom address without storing SMTP credentials
     * in that institute's settings. Mirrors the TLS/timeout properties of {@link #createCustomMailSender}.
     */
    private JavaMailSenderImpl createVerifiedSenderMailSender() {
        JavaMailSenderImpl mailSender = new JavaMailSenderImpl();
        mailSender.setHost(verifiedSenderSmtpHost);
        mailSender.setPort(verifiedSenderSmtpPort);
        mailSender.setUsername(verifiedSenderSmtpUsername);
        mailSender.setPassword(verifiedSenderSmtpPassword);

        Properties props = mailSender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.starttls.required", "true");
        props.put("mail.debug", "false");
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "10000");
        props.put("mail.smtp.writetimeout", "10000");
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.quitwait", "false");
        mailSender.setJavaMailProperties(props);
        return mailSender;
    }

    private JavaMailSenderImpl createCustomMailSender(JsonNode emailSettings) {
        JavaMailSenderImpl mailSender = new JavaMailSenderImpl();
        mailSender.setHost(emailSettings.path(NotificationConstants.HOST).asText());
        mailSender.setPort(emailSettings.path(NotificationConstants.PORT).asInt(2587));
        mailSender.setUsername(emailSettings.path(NotificationConstants.USERNAME).asText());
        mailSender.setPassword(emailSettings.path(NotificationConstants.PASSWORD).asText());

        // Add these properties for TLS
        Properties props = mailSender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true"); // This is the key part
        props.put("mail.debug", "false");

        // Connection timeout settings to prevent [EOF] authentication failures
        props.put("mail.smtp.connectiontimeout", "10000"); // 10 seconds to establish connection
        props.put("mail.smtp.timeout", "10000"); // 10 seconds for read operations
        props.put("mail.smtp.writetimeout", "10000"); // 10 seconds for write operations

        // Prevent using stale connections that cause EOF errors
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.starttls.required", "true");

        // Connection pool management - close connections after each send to avoid stale
        // connections
        props.put("mail.smtp.quitwait", "false"); // Don't wait for server response on QUIT command

        mailSender.setJavaMailProperties(props);
        return mailSender;
    }

    /**
     * (mailSender, from) as before, plus the raw EMAIL_SETTING.data.<type> node it was
     * resolved from (null when the platform default is used) so callers can read the
     * sender's sending controls without a second institute lookup.
     */
    static final class ResolvedSender extends AbstractMap.SimpleEntry<JavaMailSender, String> {
        private final JsonNode node;
        ResolvedSender(JavaMailSender sender, String from, JsonNode node) {
            super(sender, from);
            this.node = node;
        }
        JsonNode node() { return node; }
    }

    /**
     * Get mail sender config with specific email type
     * Falls back to UTILITY_EMAIL if emailType is not provided
     */
    private ResolvedSender getMailSenderConfig(String instituteId, String emailType) {
        JavaMailSender mailSenderToUse = mailSender;
        String fromToUse = from;
        JsonNode resolvedNode = null;

        if (StringUtils.hasText(instituteId)) {
            InstituteInfoDTO institute = internalService.getInstituteByInstituteIdCached(instituteId);
            try {
                if (institute != null && institute.getSetting() != null) {
                    JsonNode settings = objectMapper.readTree(institute.getSetting());

                    // Determine which email type to use - default to UTILITY_EMAIL if not specified
                    String emailTypeToUse = StringUtils.hasText(emailType) ? emailType
                            : NotificationConstants.UTILITY_EMAIL;

                    JsonNode emailSettingsData = settings
                            .path(NotificationConstants.SETTING)
                            .path(NotificationConstants.EMAIL_SETTING)
                            .path(NotificationConstants.DATA);

                    JsonNode emailConfig = emailSettingsData.path(emailTypeToUse);

                    if (!emailConfig.isMissingNode()) {
                        resolvedNode = emailConfig;
                        logger.info("Found email configuration for type: {} in institute: {}", emailTypeToUse,
                                instituteId);

                        // If this sender was set up via the SES self-serve flow but its identity
                        // is not verified yet, sending from it would be rejected by SES. Fall back
                        // to the platform default sender so mail still goes out. Backward compatible:
                        // legacy configs have no "verified" field, so this never triggers for them.
                        JsonNode verifiedNode = emailConfig.path(NotificationConstants.VERIFIED);
                        if (verifiedNode.isBoolean() && !verifiedNode.asBoolean()) {
                            logger.warn("Sender for type {} in institute {} is not SES-verified yet; "
                                    + "falling back to default sender {}", emailTypeToUse, instituteId, from);
                            return new ResolvedSender(mailSender, from, emailConfig);
                        }

                        // Check if SMTP credentials are real or dummy placeholders
                        String username = emailConfig.path(NotificationConstants.USERNAME).asText("");
                        String password = emailConfig.path(NotificationConstants.PASSWORD).asText("");

                        boolean isDummyCredentials = isDummySMTPCredentials(username, password);

                        if (isDummyCredentials) {
                            boolean isVerifiedSender = verifiedNode.isBoolean() && verifiedNode.asBoolean();
                            if (isVerifiedSender && StringUtils.hasText(verifiedSenderSmtpUsername)) {
                                // SES-verified custom sender with placeholder creds: authenticate through
                                // the dedicated SES account (env-provided) where this identity is verified,
                                // instead of the platform default sender which may be a different account
                                // that can't send from the custom address (and would fall back to support@).
                                logger.info("Routing verified sender for type {} via dedicated SES SMTP account",
                                        emailTypeToUse);
                                mailSenderToUse = createVerifiedSenderMailSender();
                            } else {
                                logger.info("Dummy SMTP credentials detected in {}, using default SMTP from environment",
                                        emailTypeToUse);
                                // Use default mail sender from Spring but override 'from' address from JSON
                                mailSenderToUse = mailSender;
                            }
                        } else if (!senderHosts.allows(emailConfig.path(NotificationConstants.HOST).asText(""))) {
                            logger.warn("SENDER_HOST_REFUSED institute={} type={}: not one of our mail servers, "
                                    + "using the platform sender", instituteId, emailTypeToUse);
                            return new ResolvedSender(mailSender, from, emailConfig);
                        } else {
                            logger.info("Real SMTP credentials found in {}, using custom SMTP configuration",
                                    emailTypeToUse);
                            // Use custom SMTP configuration from JSON
                            mailSenderToUse = createCustomMailSender(emailConfig);
                        }

                        // Always use the 'from' address from the email type configuration
                        fromToUse = resolveFromAddress(emailConfig, from);
                        logger.info("Using from address: {} from email type: {}", fromToUse, emailTypeToUse);

                    } else {
                        logger.warn("Email type {} not found in settings, trying UTILITY_EMAIL fallback",
                                emailTypeToUse);
                        // Fallback to UTILITY_EMAIL if specified type not found
                        if (!emailTypeToUse.equals(NotificationConstants.UTILITY_EMAIL)) {
                            return getMailSenderConfig(instituteId, NotificationConstants.UTILITY_EMAIL);
                        }
                        logger.info("No custom SMTP settings found, using default SMTP");
                    }
                }
            } catch (Exception e) {
                logger.error("Error parsing institute email settings for instituteId: {}. Using default SMTP.",
                        instituteId, e);
                // Continue with default settings instead of throwing
            }
        } else {
            logger.info("No instituteId provided, using default SMTP");
        }

        return new ResolvedSender(mailSenderToUse, fromToUse, resolvedNode);
    }

    /**
     * Legacy method for backward compatibility - uses UTILITY_EMAIL by default
     */
    private ResolvedSender getMailSenderConfig(String instituteId) {
        return getMailSenderConfig(instituteId, null);
    }

    /**
     * Check if SMTP credentials are dummy placeholders
     */
    private boolean isDummySMTPCredentials(String username, String password) {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            return true;
        }

        // List of dummy/placeholder values
        String[] dummyValues = {
                "SMTP_USERNAME", "SMTP_PASSWORD",
                "your_username", "your_password",
                "username", "password",
                "placeholder", "dummy",
                "changeme", "change_me",
                "example", "test"
        };

        for (String dummy : dummyValues) {
            if (username.equalsIgnoreCase(dummy) || password.equalsIgnoreCase(dummy)) {
                logger.debug("Detected placeholder SMTP credential");
                return true;
            }
        }

        return false;
    }

    /**
     * Sets the Message-ID we keep in notification_log.source_id, and hands the same reference to SES
     * as a message tag. SES overwrites the Message-ID header when it sends, but returns the tag on
     * every event of the message, so an event can find its EMAIL row instead of guessing it from the
     * recipient and the time. Saving the row can't carry an id of ours: its id is generated.
     */
    static void stampMessageRef(MimeMessage message, boolean includeSesHeader) throws MessagingException {
        String ref = UUID.randomUUID().toString();
        message.setHeader("Message-ID", messageIdOf(ref));
        if (includeSesHeader) {
            message.setHeader("X-SES-MESSAGE-TAGS", SES_TAG_MESSAGE_REF + "=" + ref);
        }
    }

    private static final java.util.regex.Pattern THREAD_MESSAGE_ID = java.util.regex.Pattern.compile("^<[^\\s<>]{1,500}>$");

    /**
     * Joins the email to the thread of the Message-ID it answers. That id came in on a stranger's
     * email, so anything but one well-formed id is dropped: a line break in it would be a new header.
     */
    static void applyReplyHeaders(MimeMessage message, String inReplyTo) throws MessagingException {
        if (inReplyTo == null) return;
        String id = inReplyTo.trim();
        if (!THREAD_MESSAGE_ID.matcher(id).matches()) return;
        message.setHeader("In-Reply-To", id);
        message.setHeader("References", id);
    }

    /** The Message-ID (and so the source_id of the EMAIL row) of a stamped message. */
    public static String messageIdOf(String ref) {
        return "<" + ref + "@notification-service>";
    }

    /**
     * Determines if SES Configuration Set header should be included for email tracking.
     * 
     * The header is included if:
     * 1. AWS SQS is enabled (required for bounce detection/blocklist feature), OR
     * 2. The original institute tracking logic allows it (preserves existing business logic)
     * 
     * This ensures bounce detection works globally while preserving existing institute preferences.
     */
    private boolean shouldIncludeSesConfigurationHeader(String instituteId) {
        if (!awsSqsEnabled) {
            return false;
        }

        // Original logic: check institute tracking preferences
        if (!StringUtils.hasText(instituteId)) {
            return true;
        }

        try {
            return instituteAnnouncementSettingsService.isEmailTrackingEnabled(instituteId);
        } catch (Exception e) {
            logger.warn("Failed to resolve email tracking setting for institute {}: {}", instituteId, e.getMessage());
            return true;
        }
    }

    public void sendEmail(String to, String subject, String rawText, String instituteId) {
        final String text = stampLoginLinks(instituteId, rawText);
        try {
            // Check if email is blocked (domain blocklist or bounced email blocklist)
            if (isEmailBlocked(to)) {
                logger.info("Skipping simple email for blocked email address: {}", to);
                return;
            }

            AbstractMap.SimpleEntry<JavaMailSender, String> config = getMailSenderConfig(instituteId);
            JavaMailSender mailSenderToUse = config.getKey();
            String fromToUse = config.getValue();

            EmailBillingClass billingClass = EmailBillingClassifier.classify(instituteId, null, "EMAIL_SERVICE");
            if (!emailBillingGate.allows(instituteId, billingClass, 1)) {
                blockedEmailStore.save(instituteId, to, null, null, subject, text, null, "EMAIL_SERVICE",
                        null, null, null, null, 1);
                return;
            }

            // Use MimeMessage to support SES configuration set header
            MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
            message.setFrom(new InternetAddress(fromToUse));
            message.setSubject(subject);
            message.setText(text);

            // Add SES configuration set header for event tracking
            boolean includeSesHeader = shouldIncludeSesConfigurationHeader(instituteId);
            if (includeSesHeader) {
                message.setHeader("X-SES-CONFIGURATION-SET", sesConfigurationSet);
            }
            stampMessageRef(message, includeSesHeader);

            mailSenderToUse.send(message);
            logger.info("Email sent successfully to {} using {}", to,
                    StringUtils.hasText(instituteId) ? "custom SMTP" : "default SMTP");

            String messageId = null;
            try { messageId = message.getMessageID(); } catch (Exception ignored) {}
            saveEmailNotificationLog(to, subject, text, "EMAIL_SERVICE", messageId, null, fromToUse, instituteId);
            emailUsageStore.recordSent(instituteId, billingClass, 1);

        } catch (Exception e) {
            logger.error("Failed to send email", e);
            SentryLogger.SentryEventBuilder.error(e)
                    .withMessage("Failed to send simple email")
                    .withTag("notification.type", "EMAIL")
                    .withTag("email.type", "SIMPLE")
                    .withTag("recipient.email", to)
                    .withTag("institute.id", instituteId != null ? instituteId : "unknown")
                    .withTag("operation", "sendEmail")
                    .send();
            throw new RuntimeException(e);
        }
    }

    /** Whether mail may go to this address: false for one that sends mail back, or has no mailbox by design. */
    public boolean takesMail(String email) {
        return !isEmailBlocked(email);
    }

    public boolean sendEmailOtp(String to, String subject, String service, String name, String otp, String instituteId) {
        return sendEmailOtp(to, subject, service, name, otp, instituteId, null);
    }

    public boolean sendEmailOtp(String to, String subject, String service, String name, String otp, String instituteId,
            OtpBrand brand) {
        return sendEmailOtp(to, subject, service, name, otp, instituteId, brand, null, null);
    }

    /**
     * @param emailType  sender key in the institute EMAIL_SETTING; null keeps the utility sender.
     * @param customBody institute template HTML carrying {{otp}}; null (or one without the
     *                   placeholder) keeps the built-in body, so a code is never sent invisibly.
     * @return false when nothing was sent because the address does not take mail ({@link #takesMail})
     */
    public boolean sendEmailOtp(String to, String subject, String service, String name, String otp, String instituteId,
            OtpBrand brand, String emailType, String customBody) {
        try {
            // Check if email is blocked (domain blocklist or bounced email blocklist)
            if (isEmailBlocked(to)) {
                logger.info("Skipping OTP email for blocked email address: {}", LogMask.email(to));
                return false;
            }

            // A branded product's OTP does not read the institute: it may not exist yet, and its
            // own sender must not win. Sent the way an SES-verified custom sender is.
            AbstractMap.SimpleEntry<JavaMailSender, String> config = brand != null
                    ? new AbstractMap.SimpleEntry<>(StringUtils.hasText(verifiedSenderSmtpUsername)
                            ? createVerifiedSenderMailSender() : mailSender, brand.from())
                    : getMailSenderConfig(instituteId, emailType);
            JavaMailSender mailSenderToUse = config.getKey();
            String fromToUse = config.getValue();
            InstituteInfoDTO instituteInfoDTO = null;

            if (brand == null && instituteId != null && StringUtils.hasText(instituteId))
                instituteInfoDTO = internalService.getInstituteByInstituteIdCached(instituteId);

            // No institute (platform OTP) keeps the platform's own name and site. With an
            // institute, every visible value is the institute's: no website means no website
            // line, never the platform's dashboard URL.
            String themeCode = brand != null ? brand.theme() : null;
            String instituteName = brand != null ? brand.name() : "Vacademy";
            String websiteUrl = brand != null ? brand.url()
                    : instituteInfoDTO == null ? "https://dash.vacademy.io" : null;
            // A branded product's logo comes from its settings (email_logo_url); none keeps the tile.
            String logoUrl = brand != null ? brand.logo() : null;
            if (instituteInfoDTO != null) {
                // Preset codes ("primary", "blue", …) and blanks are resolved to the colour the
                // institute's own portal shows; raw, they left the OTP invisible.
                themeCode = instituteInfoDTO.getInstituteThemeCode();
                instituteName = StringUtils.hasText(instituteInfoDTO.getInstituteName())
                        ? instituteInfoDTO.getInstituteName()
                        : instituteName;
                if (StringUtils.hasText(instituteInfoDTO.getWebsiteUrl())) {
                    websiteUrl = instituteInfoDTO.getWebsiteUrl();
                }
                logoUrl = instituteInfoDTO.getInstituteLogoUrl();
            }

            // Prefer the institute's real contact email for the footer; fall back to the
            // sending address, normalized so a '"Display Name <email>"' from-value never
            // leaks an HTML-tag-like "<...>" into the body.
            String footerEmail = (instituteInfoDTO != null && StringUtils.hasText(instituteInfoDTO.getEmail()))
                    ? instituteInfoDTO.getEmail().trim()
                    : normalizeFromAddress(fromToUse);

            final String emailSubject = StringUtils.hasText(subject)
                    ? fillOtpPlaceholders(subject, otp, instituteName, name)
                    : "Your One-Time Password (OTP) for " + instituteName + " Access | " + otp;

            final String emailBody = customBody != null && OTP_PLACEHOLDER.matcher(customBody).find()
                    ? fillOtpPlaceholders(customBody, otp, instituteName, name, true)
                    : OtpEmailBody.build(instituteName, themeCode, otp, logoUrl, footerEmail, websiteUrl);

            final boolean includeSesHeader = shouldIncludeSesConfigurationHeader(instituteId);

            emailDispatcher.sendEmail(() -> {
                try {
                    Session session = Session.getDefaultInstance(new Properties(), null);
                    MimeMessage message = new MimeMessage(session);

                    message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
                    message.setFrom(new InternetAddress(fromToUse));
                    message.setSubject(emailSubject);

                    // Add SES configuration set header for event tracking
                    if (includeSesHeader) {
                        message.setHeader("X-SES-CONFIGURATION-SET", sesConfigurationSet);
                    }

                    // Add HTML content
                    MimeMultipart multipart = new MimeMultipart();
                    MimeBodyPart htmlPart = new MimeBodyPart();
                    htmlPart.setContent(emailBody, "text/html; charset=utf-8");
                    multipart.addBodyPart(htmlPart);

                    message.setContent(multipart);

                    logger.info("Sending OTP email to: {}", LogMask.email(to));
                    mailSenderToUse.send(message);
                    logger.info("OTP email successfully sent to: {}", LogMask.email(to));

                    // Preserve existing OTP behavior: sourceId = calling service identifier (replies to OTP emails are not expected).
                    saveEmailNotificationLog(to, emailSubject, emailBody, "OTP_SERVICE", service, null, fromToUse);
                    emailUsageStore.recordSent(instituteId,
                            EmailBillingClassifier.classify(instituteId, null, "OTP_SERVICE"), 1);

                } catch (Exception e) {
                    logger.error("Error while sending OTP email", e);
                    SentryLogger.SentryEventBuilder.error(e)
                            .withMessage("Failed to send OTP email")
                            .withTag("notification.type", "EMAIL")
                            .withTag("email.type", "OTP")
                            .withTag("recipient.email", to)
                            .withTag("institute.id", instituteId != null ? instituteId : "unknown")
                            .withTag("operation", "sendEmailOtp")
                            .send();
                    throw new RuntimeException("Failed to send OTP email", e);
                }
            });
            return true;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("OTP email sending interrupted due to rate limiting", e);
            throw new RuntimeException("Failed to send OTP email due to rate limiting", e);
        } catch (Exception e) {
            logger.error("An error occurred while preparing the OTP email", e);
            SentryLogger.SentryEventBuilder.error(e)
                    .withMessage("Failed to prepare OTP email")
                    .withTag("notification.type", "EMAIL")
                    .withTag("email.type", "OTP")
                    .withTag("recipient.email", to)
                    .withTag("institute.id", instituteId != null ? instituteId : "unknown")
                    .withTag("operation", "prepareEmailOtp")
                    .send();
            throw new RuntimeException("An error occurred while preparing the OTP email", e);
        }
    }

    /**
     * The few placeholders an OTP email template may carry. Tolerates a space inside the
     * braces, which the template editor sometimes leaves behind. Subjects without any
     * placeholder pass through unchanged, so existing callers see no difference.
     */
    static final java.util.regex.Pattern OTP_PLACEHOLDER = java.util.regex.Pattern.compile("\\{\\{\\s*otp\\s*\\}\\}");

    static String fillOtpPlaceholders(String text, String otp, String instituteName, String name) {
        return fillOtpPlaceholders(text, otp, instituteName, name, false);
    }

    /**
     * @param html true when filling an HTML body. The name can come from a public form, so it
     *             is escaped there, and stripped of line breaks everywhere (a subject is a header).
     */
    static String fillOtpPlaceholders(String text, String otp, String instituteName, String name, boolean html) {
        if (text == null) {
            return null;
        }
        String cleanName = StringUtils.hasText(name) ? name.replaceAll("[\\r\\n\\t]+", " ").trim() : "";
        if (cleanName.length() > 80) {
            cleanName = cleanName.substring(0, 80);
        }
        String safeName = cleanName.isEmpty() ? "there"
                : html ? org.springframework.web.util.HtmlUtils.htmlEscape(cleanName) : cleanName;
        return text
                .replaceAll("\\{\\{\\s*otp\\s*\\}\\}", java.util.regex.Matcher.quoteReplacement(otp))
                .replaceAll("\\{\\{\\s*institute_name\\s*\\}\\}",
                        java.util.regex.Matcher.quoteReplacement(instituteName == null ? "" : instituteName))
                .replaceAll("\\{\\{\\s*(name|fullName|full_name)\\s*\\}\\}",
                        java.util.regex.Matcher.quoteReplacement(safeName));
    }

    public void sendHtmlEmail(String to, String subject, String service, String body, String instituteId) {
        sendHtmlEmail(to, subject, service, body, instituteId, null, null, null);
    }

    public void sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName) {
        sendHtmlEmail(to, subject, service, body, instituteId, customFromEmail, customFromName, null);
    }

    public void sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType) {
        sendHtmlEmail(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType, null, null);
    }

    /**
     * Full overload with ledger attribution: {@code correlationId} lands in
     * notification_log.correlation_id (Engagement Engine action id → exact send/read joins)
     * and {@code userId} attributes the row to a platform user (the other overloads write
     * userId=null, which makes per-user ledger queries blind to those sends).
     */
    public void sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId) {
        sendHtmlEmail(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                correlationId, userId, null, null);
    }

    /** What happened to one HTML send. Narrower overloads discard this. */
    /**
     * CAPPED (Q3): the sender's daily cap is reached and the mail was NOT queued, because its caller
     * reschedules it itself (the engagement engine). DEFERRED: queued for the next window.
     */
    public enum SendOutcome { SENT, DEFERRED, SKIPPED_BLOCKED, SKIPPED_UNSUBSCRIBED, SKIPPED_NO_CREDITS, CAPPED }

    /**
     * Widest overload: adds copy recipients ({@code cc} + {@code ccMode}) on top of the ledger
     * attribution above. Copies are resolved per-institute by {@code EmailCcResolver} and passed
     * down from {@code UnifiedSendService}; all narrower overloads pass null and behave exactly
     * as before.
     *
     * Sending controls (both read from the sender's EMAIL_SETTING.data.<type> node):
     *  - a recipient who unsubscribed from this institute is skipped when the send is
     *    promotional (or the sender opted every type in via list_unsubscribe);
     *  - a sender with max_per_day reserves a slot atomically; past the cap the email is
     *    written to deferred_email and replayed when the next window opens.
     */
    public SendOutcome sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId, List<String> cc, String ccMode) {
        return sendHtmlEmail(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                correlationId, userId, cc, ccMode, null);
    }

    /**
     * As above, with the email's billing class decided by the caller (UnifiedSendService knows the
     * original caller and template). Null classifies it from {@code service}.
     */
    public SendOutcome sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId, List<String> cc, String ccMode, EmailBillingClass billingClass) {
        return sendHtmlEmail(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                correlationId, userId, cc, ccMode, billingClass, null);
    }

    /**
     * As above, with extra keys for the log row's message_payload beside the subject: the template
     * the email was built from and who sent it (see {@link #logPayload}). A send deferred by the
     * daily cap or held for credits is logged later without them.
     */
    public SendOutcome sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId, List<String> cc, String ccMode, EmailBillingClass billingClass,
            Map<String, String> logMeta) {
        return doSendHtml(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                correlationId, userId, cc, ccMode, false, null, billingClass, logMeta, KeptText.FULL, false);
    }

    /**
     * As above, for a mail its caller has looked at: {@code kept} says what the history holds of it,
     * and nothing else about the send differs. {@code inReplyTo} as in {@link #sendHtmlEmailReply},
     * or null.
     */
    public SendOutcome sendHtmlEmail(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId, List<String> cc, String ccMode, EmailBillingClass billingClass,
            Map<String, String> logMeta, String inReplyTo, KeptText kept) {
        return doSendHtml(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                correlationId, userId, cc, ccMode, false, inReplyTo, billingClass, logMeta, kept, false);
    }

    /**
     * A mail for its reader, like a staff member's login details. We do not keep its text:
     * {@link #CONFIDENTIAL_NOTE} in the log row, and never held for later (free of charge, and not
     * stopped by the sender's daily cap). {@code cc} is what the institute switched on for this mail.
     */
    public SendOutcome sendConfidentialHtmlEmail(String to, String subject, String service, String body,
            String instituteId, String customFromEmail, String customFromName, String emailType,
            List<String> cc, String ccMode, Map<String, String> logMeta) {
        return sendConfidentialHtmlEmail(to, subject, service, body, instituteId, customFromEmail, customFromName,
                emailType, cc, ccMode, logMeta, KeptText.NOTE);
    }

    /** As above, where {@code kept} also says whether the log row can have the subject. */
    public SendOutcome sendConfidentialHtmlEmail(String to, String subject, String service, String body,
            String instituteId, String customFromEmail, String customFromName, String emailType,
            List<String> cc, String ccMode, Map<String, String> logMeta, KeptText kept) {
        return doSendHtml(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                null, null, cc, ccMode, false, null, EmailBillingClass.FREE, logMeta, kept, true);
    }

    /**
     * A mail that belongs to no institute, from the platform's own sender. With {@code keep_text}
     * false the log row keeps a note in place of the text.
     */
    public SendOutcome sendPlatformEmail(PlatformEmailRequest request) {
        String to = request.to().trim();
        if (Boolean.FALSE.equals(request.keepText())) {
            return sendConfidentialHtmlEmail(to, request.subject(), request.source(), request.body(), null, null,
                    null, null, null, null, null);
        }
        return sendHtmlEmail(to, request.subject(), request.source(), request.body(), null, null, null, null, null,
                null, null, null);
    }

    /**
     * An answer to an email: as the widest overload, joined to that thread. A send deferred by the
     * sender's daily cap goes out later without the thread headers (deferred_email has no column for
     * them), so it arrives as a new conversation with the same subject.
     */
    public SendOutcome sendHtmlEmailReply(String to, String subject, String service, String body, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId, List<String> cc, String ccMode, String inReplyTo) {
        return doSendHtml(to, subject, service, body, instituteId, customFromEmail, customFromName, emailType,
                correlationId, userId, cc, ccMode, false, inReplyTo, null, null, KeptText.FULL, false);
    }

    /**
     * Replay of a deferred row. If the cap is still reached the outcome is DEFERRED and NO new
     * row is written — the drainer pushes the existing rows to the next window itself. The row's id
     * says what the history keeps of the mail, and {@link CredentialMailText#ofWaiting} for one that
     * says nothing.
     */
    public SendOutcome sendDeferred(DeferredEmail d, List<String> cc) {
        return doSendHtml(d.getToEmail(), d.getSubject(), d.getService(), d.getBody(), d.getInstituteId(),
                d.getCustomFromEmail(), d.getCustomFromName(), d.getEmailType(), d.getCorrelationId(), d.getUserId(),
                cc, d.getCcMode(), true, null, null, null,
                credentialMailText.ofWaiting(d.getId(), d.getSubject(), d.getBody()), false);
    }

    /** Log source of the engagement engine's sends (UnifiedSendService.ENGAGEMENT_ENGINE_SOURCE). */
    static final String ENGINE_SOURCE = "ENGAGEMENT_ENGINE";

    /** The engine writing first, as opposed to answering an email the person sent (Q1). */
    static boolean isEngineOutreach(String service, String inReplyTo) {
        return ENGINE_SOURCE.equals(service) && (inReplyTo == null || inReplyTo.isBlank());
    }

    /** True when this recipient opted out and the sender/type honours opt-outs. */
    public boolean isUnsubscribed(String email, String instituteId, String emailType) {
        if (instituteId == null || email == null) return false;
        try {
            SenderPolicy policy = SenderPolicy.from(getMailSenderConfig(instituteId, emailType).node());
            return policy.unsubscribeApplies(emailType) && emailUnsubscribeService.isUnsubscribed(email, instituteId);
        } catch (Exception e) {
            return false;
        }
    }

    public LocalDateTime nextWindowFor(String instituteId, String emailType) {
        try {
            return SenderPolicy.from(getMailSenderConfig(instituteId, emailType).node()).nextWindow();
        } catch (Exception e) {
            return LocalDateTime.now().plusDays(1);
        }
    }

    public EmailSendingStatusDTO sendingStatus(String instituteId, String emailType) {
        ResolvedSender cfg = getMailSenderConfig(instituteId, emailType);
        SenderPolicy p = SenderPolicy.from(cfg.node());
        String fromEmail = normalizeFromAddress(cfg.getValue());
        String key = SenderPolicy.senderKey(instituteId, emailType, fromEmail);
        return EmailSendingStatusDTO.builder()
                .instituteId(instituteId)
                .emailType(emailType)
                .fromEmail(fromEmail)
                .maxPerDay(p.maxPerDay())
                .sentToday(emailDailyQuotaService.sentToday(key, p.today()))
                .deferredPending(deferredEmailService.pendingForSender(key))
                .timezone(p.zone().getId())
                .sendAfterHour(p.sendAfterHour())
                .nextWindow(p.capped() ? p.nextWindow().toString() : null)
                .pausedToday(p.pausedToday())
                .skipWeekends(p.skipWeekends())
                .rampEnabled(p.ramp() != null)
                .rampCeiling(p.ramp() != null ? p.ramp().ceiling() : 0)
                .rampStartedOn(p.ramp() != null && p.ramp().startedOn() != null ? p.ramp().startedOn().toString() : null)
                .rampNextIncreaseOn(p.ramp() != null && p.ramp().nextIncreaseAfter(p.today()) != null
                        ? p.ramp().nextIncreaseAfter(p.today()).toString() : null)
                .unsubscribeFooter(p.unsubscribeApplies(emailType))
                .unsubscribedCount(emailUnsubscribeService.countActive(instituteId))
                .build();
    }

    /** Call off every email still queued behind this sender's daily cap. */
    public int cancelQueued(String instituteId, String emailType, String reason) {
        ResolvedSender cfg = getMailSenderConfig(instituteId, emailType);
        String key = SenderPolicy.senderKey(instituteId, emailType, normalizeFromAddress(cfg.getValue()));
        return deferredEmailService.cancelPending(key, reason);
    }

    private SendOutcome doSendHtml(String to, String subject, String service, String rawBody, String instituteId,
            String customFromEmail, String customFromName, String emailType,
            String correlationId, String userId, List<String> cc, String ccMode, boolean fromQueue,
            String inReplyTo, EmailBillingClass requestedBillingClass, Map<String, String> logMeta,
            KeptText kept, boolean neverHeld) {
        final String body = stampLoginLinks(instituteId, rawBody);
        try {
            // Check if email is blocked (domain blocklist or bounced email blocklist)
            if (isEmailBlocked(to)) {
                logger.info("Skipping HTML email for blocked email address: {}", LogMask.email(to));
                return SendOutcome.SKIPPED_BLOCKED;
            }

            ResolvedSender config = getMailSenderConfig(instituteId, emailType);
            final JavaMailSender finalMailSender = config.getKey();
            String fromEmail = config.getValue();
            final SenderPolicy policy = SenderPolicy.from(config.node());
            // Q1: the engagement engine's own outreach is unsolicited mail whatever sender type the engine
            // uses (UTILITY_EMAIL by default): it carries the unsubscribe footer and one-click headers, and
            // skips people who unsubscribed from the institute. Not an answer to the person's own email.
            final boolean unsubApplies = instituteId != null
                    && (policy.unsubscribeApplies(emailType) || isEngineOutreach(service, inReplyTo));

            if (unsubApplies && emailUnsubscribeService.isUnsubscribed(to, instituteId)) {
                logger.info("Skipping HTML email to {}: unsubscribed from institute {}", to, instituteId);
                return SendOutcome.SKIPPED_UNSUBSCRIBED;
            }

            logger.info("Sending HTML email to: {} using emailType: {} for service: {}", LogMask.email(to), emailType,
                    service);

            // Determine final from address - custom email takes highest priority
            final String finalFromEmail;
            if (customFromEmail != null && !customFromEmail.trim().isEmpty()) {
                finalFromEmail = customFromEmail;
                logger.info("Using custom from email: {} for service: {}", customFromEmail, service);
            } else {
                finalFromEmail = fromEmail;
                logger.info("Using from email from config: {} for service: {}", fromEmail, service);
            }

            // Determine final from name (see resolveFromName for the bare-address fallback).
            final String finalFromName = resolveFromName(customFromEmail, customFromName, fromEmail);

            // Email billing: stop it here when the institute is out of free allowance and credits,
            // before a daily-cap slot is spent on it. Kept in email_blocked for a later resend.
            final EmailBillingClass billingClass =
                    EmailBillingClassifier.classify(instituteId, requestedBillingClass, service);
            final int billingUnits = EmailUnits.of(cc, 0);
            if (!emailBillingGate.allows(instituteId, billingClass, billingUnits)) {
                // Engine mail is not kept for a resend from Email usage: the engine tries it again itself,
                // and both would send it (Q3, Q6).
                if (!ENGINE_SOURCE.equals(service)) {
                    keepBlocked(kept, instituteId, to, cc, ccMode, subject, body, emailType, service,
                            customFromEmail, customFromName, userId, null, billingUnits);
                }
                return SendOutcome.SKIPPED_NO_CREDITS;
            }

            // Daily cap: reserve a slot or hand the email to the deferred queue. A weekend
            // pause is checked first — it is not "cap 0" (that means unlimited), and no slot
            // should be consumed on a day nothing may go out.
            if (policy.capped()) {
                String senderKey = SenderPolicy.senderKey(instituteId, emailType, normalizeFromAddress(finalFromEmail));
                boolean allowed = !policy.pausedToday()
                        && emailDailyQuotaService.tryReserve(senderKey, policy.today(), policy.maxPerDay());
                if (!allowed && !neverHeld) {
                    // Q3: the engine's mail is not queued. A replay re-checked nothing (an opt-out or a
                    // handover since), dropped the thread headers and went out at the sender's window,
                    // 05:30 IST by default; the engine reschedules it and checks again when it sends.
                    if (!fromQueue && ENGINE_SOURCE.equals(service)) {
                        return SendOutcome.CAPPED;
                    }
                    if (!fromQueue) {
                        if (kept == KeptText.FULL) {
                            deferredEmailService.defer(senderKey, policy.nextWindow(), instituteId, emailType, to,
                                    subject, body, service, customFromEmail, customFromName, correlationId, userId,
                                    cc, ccMode);
                        } else {
                            deferredEmailService.defer(senderKey, policy.nextWindow(), instituteId, emailType, to,
                                    subject, body, service, customFromEmail, customFromName, correlationId, userId,
                                    cc, ccMode, kept);
                        }
                    }
                    return SendOutcome.DEFERRED;
                }
            }

            String emailSubject = StringUtils.hasText(subject) ? subject : "This is a very important email";
            // Footer names the sender the way the inbox shows it: explicit display name, else the
            // name stored in the config's "Name <addr>" from-string, else the bare address.
            final String footerSender = finalFromName != null ? finalFromName
                    : (displayNameOf(fromEmail) != null ? displayNameOf(fromEmail) : normalizeFromAddress(finalFromEmail));
            final String emailBody = unsubApplies
                    ? unsubscribeMailer.withFooter(body, instituteId, to, policy, footerSender)
                    : body;

            final boolean includeSesHeader = shouldIncludeSesConfigurationHeader(instituteId);

            emailDispatcher.sendEmail(() -> {
                try {
                    MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
                    message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
                    applyCopyRecipients(message, cc, ccMode);

                    // Set from address with optional display name
                    if (finalFromName != null) {
                        message.setFrom(new InternetAddress(finalFromEmail, finalFromName));
                    } else {
                        message.setFrom(new InternetAddress(finalFromEmail));
                    }

                    message.setSubject(emailSubject);

                    // Add SES configuration set header for event tracking
                    if (includeSesHeader) {
                        message.setHeader("X-SES-CONFIGURATION-SET", sesConfigurationSet);
                    }
                    stampMessageRef(message, includeSesHeader);
                    applyReplyHeaders(message, inReplyTo);
                    applyEngineReplyTo(message, service, instituteId);
                    // RFC 8058 one-click unsubscribe headers for commercial mail
                    if (unsubApplies) {
                        unsubscribeMailer.addHeaders(message, instituteId, to);
                    }

                    MimeMultipart multipart = new MimeMultipart();
                    MimeBodyPart htmlPart = new MimeBodyPart();
                    htmlPart.setContent(emailBody, "text/html; charset=utf-8");
                    multipart.addBodyPart(htmlPart);

                    message.setContent(multipart);
                    finalMailSender.send(message);

                    String messageId = null;
                    try { messageId = message.getMessageID(); } catch (Exception ignored) {}
                    saveEmailNotificationLog(to, kept.subject(emailSubject), kept.text(emailBody),
                            service != null ? service : "HTML_EMAIL_SERVICE", messageId, userId, finalFromEmail,
                            instituteId, correlationId, logMeta);
                    emailUsageStore.recordSent(instituteId, billingClass, billingUnits);

                } catch (Exception e) {
                    logger.error("Failed to send HTML email to: {}", LogMask.email(to), e);
                    SentryLogger.SentryEventBuilder.error(e)
                            .withMessage("Failed to send HTML email")
                            .withTag("notification.type", "EMAIL")
                            .withTag("email.type", emailType != null ? emailType : "HTML")
                            .withTag("recipient.email", LogMask.email(to))
                            .withTag("institute.id", instituteId != null ? instituteId : "unknown")
                            .withTag("service", service != null ? service : "unknown")
                            .withTag("operation", "sendHtmlEmail")
                            .send();
                    throw new RuntimeException("Failed to send HTML email", e);
                }
            });
            return SendOutcome.SENT;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Failed to send HTML email due to rate limiting", e);
        }
    }

    /** A mail stopped for credits waits in email_blocked with its text; {@code kept} goes along with it. */
    private void keepBlocked(KeptText kept, String instituteId, String to, List<String> cc, String ccMode,
            String subject, String body, String emailType, String service, String customFromEmail,
            String customFromName, String userId, Map<String, byte[]> attachments, int units) {
        if (kept == KeptText.FULL) {
            blockedEmailStore.save(instituteId, to, cc, ccMode, subject, body, emailType, service,
                    customFromEmail, customFromName, userId, attachments, units);
        } else {
            blockedEmailStore.save(instituteId, to, cc, ccMode, subject, body, emailType, service,
                    customFromEmail, customFromName, userId, attachments, units, kept);
        }
    }

    public void sendAttachmentEmail(String to, String subject, String service, String body,
            Map<String, byte[]> attachments, String instituteId) {
        sendAttachmentEmail(to, subject, service, body, attachments, instituteId, null);
    }

    public void sendAttachmentEmail(String to, String subject, String service, String body,
            Map<String, byte[]> attachments, String instituteId, String emailType) {
        sendAttachmentEmail(to, subject, service, body, attachments, instituteId, emailType, null, null);
    }

    /**
     * Attachment send with copy recipients. Copies receive the SAME attachment payload (typically
     * the invoice/receipt PDF) as the primary recipient, which is the point of an accounts BCC.
     */
    public void sendAttachmentEmail(String to, String subject, String service, String body,
            Map<String, byte[]> attachments, String instituteId, String emailType,
            List<String> cc, String ccMode) {
        sendAttachmentEmail(to, subject, service, body, attachments, instituteId, emailType, cc, ccMode, null);
    }

    /**
     * As above, with the billing class decided by the caller (null classifies it from
     * {@code service}). Returns SKIPPED_NO_CREDITS when email billing stopped it, else SENT
     * (handed to the dispatcher) or SKIPPED_BLOCKED (bounced/blocklisted address).
     */
    public SendOutcome sendAttachmentEmail(String to, String subject, String service, String body,
            Map<String, byte[]> attachments, String instituteId, String emailType,
            List<String> cc, String ccMode, EmailBillingClass requestedBillingClass) {
        return sendAttachmentEmail(to, subject, service, body, attachments, instituteId, emailType, cc, ccMode,
                requestedBillingClass, null, null);
    }

    /**
     * Same, from {@code customFromEmail} when set (a product's own verified sender, e.g. its invoice
     * mail); null keeps the institute's configured sender exactly as before.
     */
    public SendOutcome sendAttachmentEmail(String to, String subject, String service, String body,
            Map<String, byte[]> attachments, String instituteId, String emailType,
            List<String> cc, String ccMode, EmailBillingClass requestedBillingClass,
            String customFromEmail, String customFromName) {
        return sendAttachmentEmail(to, subject, service, body, attachments, instituteId, emailType, cc, ccMode,
                requestedBillingClass, customFromEmail, customFromName, null);
    }

    /**
     * Same, with {@code logMeta} (template name, who sent it) written onto the log row the way
     * {@link #sendHtmlEmail} writes it, so a resent email with attachments still shows who resent it.
     */
    public SendOutcome sendAttachmentEmail(String to, String subject, String service, String body,
            Map<String, byte[]> attachments, String instituteId, String emailType,
            List<String> cc, String ccMode, EmailBillingClass requestedBillingClass,
            String customFromEmail, String customFromName, Map<String, String> logMeta) {
        return sendAttachmentEmail(to, subject, service, body, attachments, instituteId, emailType, cc, ccMode,
                requestedBillingClass, customFromEmail, customFromName, logMeta, KeptText.FULL);
    }

    /** Same, with what the history keeps of the mail's text; the files are kept either way. */
    public SendOutcome sendAttachmentEmail(String to, String subject, String service, String rawBody,
            Map<String, byte[]> attachments, String instituteId, String emailType,
            List<String> cc, String ccMode, EmailBillingClass requestedBillingClass,
            String customFromEmail, String customFromName, Map<String, String> logMeta, KeptText kept) {
        final String body = stampLoginLinks(instituteId, rawBody);
        try {
            // Check if email is blocked (domain blocklist or bounced email blocklist)
            if (isEmailBlocked(to)) {
                logger.info("Skipping attachment email for blocked email address: {}", to);
                return SendOutcome.SKIPPED_BLOCKED;
            }

            logger.info("Preparing to send email with attachments to: {}", LogMask.email(to));

            // Use emailType parameter, default to UTILITY_EMAIL if not specified
            AbstractMap.SimpleEntry<JavaMailSender, String> config = getMailSenderConfig(instituteId, emailType);
            JavaMailSender mailSenderToUse = config.getKey();
            String fromToUse = config.getValue();

            final String emailSubject = StringUtils.hasText(subject)
                    ? subject
                    : "This is a very important email";
            final String emailBody = body;

            final EmailBillingClass billingClass =
                    EmailBillingClassifier.classify(instituteId, requestedBillingClass, service);
            final int billingUnits = EmailUnits.of(cc, EmailUnits.attachmentBytes(attachments));
            if (!emailBillingGate.allows(instituteId, billingClass, billingUnits)) {
                keepBlocked(kept, instituteId, to, cc, ccMode, subject, body, emailType, service,
                        null, null, null, attachments, billingUnits);
                return SendOutcome.SKIPPED_NO_CREDITS;
            }

            final boolean includeSesHeader = shouldIncludeSesConfigurationHeader(instituteId);

            emailDispatcher.sendEmail(() -> {
                try {
                    logger.info("Setting up email session and message...");
                    Session session = Session.getDefaultInstance(new Properties(), null);
                    MimeMessage message = new MimeMessage(session);

                    message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
                    applyCopyRecipients(message, cc, ccMode);
                    if (StringUtils.hasText(customFromEmail)) {
                        String name = resolveFromName(customFromEmail, customFromName, fromToUse);
                        message.setFrom(StringUtils.hasText(name)
                                ? new InternetAddress(customFromEmail.trim(), name)
                                : new InternetAddress(customFromEmail.trim()));
                    } else {
                        message.setFrom(new InternetAddress(fromToUse));
                    }
                    message.setSubject(emailSubject);

                    // Add SES configuration set header for event tracking
                    if (includeSesHeader) {
                        message.setHeader("X-SES-CONFIGURATION-SET", sesConfigurationSet);
                    }
                    stampMessageRef(message, includeSesHeader);

                    MimeMultipart multipart = new MimeMultipart();

                    // Add HTML body
                    MimeBodyPart htmlPart = new MimeBodyPart();
                    htmlPart.setContent(emailBody, "text/html; charset=utf-8");
                    multipart.addBodyPart(htmlPart);

                    // Add attachments
                    if (attachments != null && !attachments.isEmpty()) {
                        for (Map.Entry<String, byte[]> entry : attachments.entrySet()) {
                            byte[] data = entry.getValue();
                            if (data != null && data.length > 0) {
                                MimeBodyPart attachmentPart = new MimeBodyPart();
                                ByteArrayDataSource dataSource = new ByteArrayDataSource(data, "application/pdf");
                                attachmentPart.setDataHandler(new DataHandler(dataSource));
                                attachmentPart.setFileName(entry.getKey());
                                multipart.addBodyPart(attachmentPart);
                            }
                        }
                    }

                    message.setContent(multipart);

                    logger.info("Sending email to: {}", to);
                    mailSenderToUse.send(message);
                    logger.info("Email successfully sent to: {}", to);

                    String messageId = null;
                    try { messageId = message.getMessageID(); } catch (Exception ignored) {}
                    String logId = saveEmailNotificationLog(to, kept.subject(emailSubject), kept.text(emailBody),
                            service != null ? service : "ATTACHMENT_EMAIL_SERVICE", messageId, null, fromToUse,
                            instituteId, null, logMeta);
                    // Keep the files against the row, so the student timeline can resend them.
                    if (attachmentStore != null) {
                        attachmentStore.save(logId, attachments);
                    }
                    emailUsageStore.recordSent(instituteId, billingClass, billingUnits);

                } catch (MessagingException | java.io.UnsupportedEncodingException e) {
                    logger.error("Error while preparing or sending the email", e);
                    SentryLogger.SentryEventBuilder.error(e)
                            .withMessage("Failed to send email with attachments")
                            .withTag("notification.type", "EMAIL")
                            .withTag("email.type", "ATTACHMENT")
                            .withTag("recipient.email", to)
                            .withTag("institute.id", instituteId != null ? instituteId : "unknown")
                            .withTag("attachment.count", String.valueOf(attachments != null ? attachments.size() : 0))
                            .withTag("operation", "sendAttachmentEmail")
                            .send();
                    throw new RuntimeException("Failed to send email with attachments", e);
                }
            });
            return SendOutcome.SENT;

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Email sending interrupted due to rate limiting", e);
            throw new RuntimeException("Failed to send email due to rate limiting", e);
        } catch (Exception e) {
            logger.error("An error occurred while preparing the email", e);
            SentryLogger.SentryEventBuilder.error(e)
                    .withMessage("Failed to prepare attachment email")
                    .withTag("notification.type", "EMAIL")
                    .withTag("email.type", "ATTACHMENT")
                    .withTag("recipient.email", to)
                    .withTag("institute.id", instituteId != null ? instituteId : "unknown")
                    .withTag("attachment.count", String.valueOf(attachments != null ? attachments.size() : 0))
                    .withTag("operation", "prepareAttachmentEmail")
                    .send();
            throw new RuntimeException("An error occurred while preparing the email", e);
        }
    }

    /**
     * Resolve the from email address that would be used for a given institute and email type.
     * Useful for checking unsubscribe preferences before sending.
     */
    public String resolveFromEmailAddress(String instituteId, String emailType) {
        try {
            AbstractMap.SimpleEntry<JavaMailSender, String> config = getMailSenderConfig(instituteId, emailType);
            return config.getValue();
        } catch (Exception e) {
            logger.warn("Failed to resolve from address for institute {} emailType {}: {}", instituteId, emailType, e.getMessage());
            return from;
        }
    }

    /**
     * Resolve all available email senders for an institute (type + from address).
     */
    public List<EmailSenderInfo> listInstituteEmailSenders(String instituteId) {
        Set<EmailSenderInfo> senders = new LinkedHashSet<>();
        senders.add(new EmailSenderInfo(NotificationConstants.UTILITY_EMAIL, from));

        if (!StringUtils.hasText(instituteId)) {
            return new ArrayList<>(senders);
        }

        try {
            List<EmailConfigDTO> configurations = emailConfigurationService.getEmailConfigurations(instituteId);
            configurations.stream()
                    .filter(Objects::nonNull)
                    .forEach(config -> {
                        String type = config.getType();
                        String email = config.getEmail();
                        if (StringUtils.hasText(type) && StringUtils.hasText(email)) {
                            senders.add(new EmailSenderInfo(type.trim().toUpperCase(), email.trim()));
                        }
                    });
        } catch (Exception e) {
            logger.warn("Failed to resolve institute email senders for {}: {}", instituteId, e.getMessage());
        }

        return new ArrayList<>(senders);
    }

    private String resolveFromAddress(JsonNode config, String defaultFrom) {
        if (config == null || config.isMissingNode()) {
            return defaultFrom;
        }

        String fromAddress = config.path(NotificationConstants.FROM).asText(null);
        if (!StringUtils.hasText(fromAddress)) {
            fromAddress = config.path("fromEmail").asText(null);
        }
        if (!StringUtils.hasText(fromAddress)) {
            fromAddress = config.path("fromAddress").asText(null);
        }
        if (!StringUtils.hasText(fromAddress)) {
            fromAddress = config.path("from_email").asText(null);
        }
        if (!StringUtils.hasText(fromAddress)) {
            fromAddress = config.path("from_email_address").asText(null);
        }
        if (!StringUtils.hasText(fromAddress)) {
            fromAddress = config.path("email").asText(null);
        }

        if (!StringUtils.hasText(fromAddress)) {
            return defaultFrom;
        }
        return fromAddress.trim();
    }

    public static class EmailSenderInfo {
        private final String emailType;
        private final String fromAddress;

        public EmailSenderInfo(String emailType, String fromAddress) {
            this.emailType = emailType;
            this.fromAddress = fromAddress;
        }

        public String getEmailType() {
            return emailType;
        }

        public String getFromAddress() {
            return fromAddress;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o)
                return true;
            if (!(o instanceof EmailSenderInfo that))
                return false;
            return Objects.equals(emailType, that.emailType) &&
                    Objects.equals(fromAddress, that.fromAddress);
        }

        @Override
        public int hashCode() {
            return Objects.hash(emailType, fromAddress);
        }
    }
}