package vacademy.io.notification_service.features.send.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UnifiedSendRequest {

    private String instituteId;

    /**
     * Channel: WHATSAPP, EMAIL, PUSH, SYSTEM_ALERT
     */
    private String channel;

    /**
     * For WhatsApp template messages or email template IDs
     */
    private String templateName;

    private String languageCode;

    private List<Recipient> recipients;

    /**
     * Learners to email, in place of {@link #recipients}: one bulk email to thousands of learners
     * arrives as their ids, and each recipient is built on the server while the send runs. See
     * {@link LearnerRecipients}.
     */
    private LearnerRecipients learners;

    private SendOptions options;

    /**
     * When TRUE, the send is queued to the durable batch processor regardless of
     * recipient count. Bulk callers (audience blasts, list bulk-actions) must set
     * this: a multi-recipient sync send loops one provider call per recipient and
     * can outlive the internal 30s HTTP read timeout, surfacing as a 510 to the
     * caller even though delivery continues server-side.
     */
    private Boolean forceAsync;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Recipient {
        private String phone;
        private String email;
        private String userId;
        private String name;

        /**
         * Named variables: {"name": "Shreyash", "payment_link": "https://..."}
         * For WhatsApp, the service maps these to positional params using the template definition.
         * For Email, these replace {{key}} placeholders directly.
         */
        private Map<String, String> variables;

        /**
         * Email attachments (base64-encoded). Each entry: filename → base64 content.
         * Only used for EMAIL channel. Ignored for WhatsApp/Push.
         */
        private List<Attachment> attachments;
    }

    /**
     * A bulk email to learners given by id. Their rows come from admin-core a block at a time while the
     * send runs, and each learner's variables are filled the way the admin app fills them, so the email
     * reads the same as one sent with every recipient listed.
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LearnerRecipients {
        private List<String> userIds;
        /** Variables that are the same for every learner (institute details, today's date), as the admin app filled them. */
        private Map<String, String> sharedVariables;
        /** True when the message has no {{variables}}: each learner then gets only name and email. */
        private Boolean minimalVariables;
        /** Origin of the admin app, for {{student_unique_link}}. */
        private String studentLinkBase;
        /** The admin's date format (java.time pattern) for {{registration_date}}; null for d/M/yyyy. */
        private String datePattern;
        /** The admin's time zone, for {{registration_date}}. */
        private String timeZone;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Attachment {
        private String filename;
        private String contentBase64; // base64-encoded file content
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SendOptions {
        // Email options
        private String emailSubject;
        private String emailBody;
        private String emailType; // UTILITY_EMAIL, PROMOTIONAL_EMAIL, TRANSACTIONAL_EMAIL
        /** Bulk marketing mail: add the unsubscribe footer when that keeps the same sender. */
        private Boolean commercialBulk;
        private String previewText; // Hidden preview text shown in inbox before opening
        @JsonProperty("fromEmail")
        private String fromEmail;
        @JsonProperty("fromName")
        private String fromName;
        /** The Message-ID this email answers, so it joins that thread in the recipient's inbox. */
        private String inReplyTo;

        // WhatsApp options
        private String headerType; // image, video, document
        private String headerUrl;
        private Map<String, String> buttonUrlParams; // {"0": "https://..."}
        /**
         * Channel id of the WhatsApp number to send from (phone number id; the number for WATI),
         * as the sender picker gives it. Blank or not the institute's: the active number.
         */
        private String whatsappSender;

        // Push notification options
        private String pushTitle;
        private String pushBody;
        private Map<String, String> pushData;

        // Rate limiting (optional — for bulk sends like announcements)
        private Integer rateLimitPerSecond;

        /**
         * Explicit copy recipients for EMAIL sends. When null/empty the send falls back to the
         * institute's configured {@code emailCc} block, matched on {@link #source} — see
         * {@code EmailCcResolver}. Set this only to override the institute config for one send.
         * Ignored by WhatsApp/Push, which have no copy-recipient concept.
         */
        private List<String> cc;

        /**
         * "CC" (visible to the primary recipient) or "BCC" (hidden). Defaults to BCC when unset,
         * because copies are almost always internal staff who should not be exposed on a
         * learner-facing receipt. Only meaningful alongside {@link #cc}.
         */
        private String ccMode;

        /**
         * Email billing class: FREE (OTP, password reset, login credentials), ESSENTIAL (payment
         * receipts, invoices: charged, never blocked) or BILLABLE. Null lets notification-service
         * decide from {@link #source} and the template.
         */
        private String billingClass;

        /**
         * EMAIL only: a mail for its reader, like a staff member's login details. The stored log row
         * keeps a note instead of the text. No attachments, and no copies except those the institute
         * itself switched on for this kind of mail ({@link #cc} is ignored).
         */
        private Boolean confidential;

        /**
         * Beside {@link #confidential}: only the text is confidential. The stored log row keeps the note,
         * and everything else (the sender's daily cap, {@link #cc}, attachments, ids) is as for any other
         * mail.
         */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private Boolean confidentialTextOnly;

        // General
        private String source;  // caller identifier for logging
        private String sourceId;

        /**
         * Recipients in the whole send when it arrives in parts (same sourceId on each). The first part
         * checks credits for all of them, so a send the institute cannot pay for is refused before any
         * part goes out rather than stopping half way.
         */
        private Integer plannedTotal;

        /**
         * Who is sending, for the WhatsApp Inbox and student timeline ("sent by workflow X"):
         * WORKFLOW + workflow id + workflow name. Stored on the log row's message_payload only —
         * notification_log.source / correlation_id are left exactly as before.
         */
        private String originType;
        private String originId;
        private String originName;

        /**
         * Name of the template an EMAIL was built from, recorded on the log row so the student
         * timeline can show it. Display only: unlike the request-level templateName it never
         * triggers a template lookup, so callers that render the template themselves (workflows,
         * campaigns, resends) pass the name here.
         */
        private String logTemplateName;

        /**
         * EMAIL only: the notification_log id of an email being resent. The files that email carried
         * are attached again, to a recipient with no attachments of its own, and only when that
         * recipient is the address the original went to, in the same institute. This endpoint is
         * open, so naming a log id never sends its files anywhere they had not already gone.
         */
        private String resendAttachmentsOfLogId;
    }
}
