package vacademy.io.admin_core_service.features.workflow.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.workflow.controller.WorkflowCatalogController;
import vacademy.io.admin_core_service.features.workflow.enums.WorkflowTriggerEvent;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which top-level {@code #ctx[...]} keys each trigger event actually puts on the seed context.
 *
 * <p>Exists because the AI drafter and admins can only reference keys they are told about, and a
 * key that is NOT there fails in the worst possible way: a CUSTOM_EXPRESSION idempotency key such
 * as {@code #ctx['lead']['id']} throws inside SpEL, and {@code WorkflowTriggerService} then skips
 * the trigger — no execution row, nothing in the Executions tab. (Audited 2026-09-11: the AI
 * catalog advertised a {@code lead} key for AUDIENCE_LEAD_SUBMISSION that no emitter sets.)</p>
 *
 * <p>The audited events below were read off their emitters — the file is named next to each so
 * the list can be re-checked when an emitter changes. Lead-SLA and assessment events delegate to
 * {@link WorkflowCatalogController#getTriggerContextVariables()}, which is already the admin-facing
 * token list for those events. Events not covered return {@link Optional#empty()} and are not
 * validated — an unknown event must never produce a false error.</p>
 */
@Component
@RequiredArgsConstructor
public class TriggerContextKeyRegistry {

    private final WorkflowCatalogController workflowCatalogController;

    /** Matches the first-level key of a {@code #ctx['key']} reference. */
    private static final Pattern CTX_KEY = Pattern.compile("#ctx\\['([^']+)'\\]");

    /**
     * Keys {@code WorkflowTriggerService} stamps on every seed context before the engine runs.
     * Note that only {@code triggerId}, {@code eventName} and {@code eventId} exist at idempotency
     * key time (see {@code CustomExpressionKeyGenerator}); the rest are added just after.
     */
    public static final Set<String> ENGINE_KEYS = Set.of(
            "triggerId", "eventName", "eventId", "instituteId", "triggerEvents", "executionId",
            "eventAppliedType", "isGlobalTrigger", "triggerTime");

    /** Keys available while the CUSTOM_EXPRESSION idempotency key is being evaluated. */
    public static final Set<String> IDEMPOTENCY_TIME_ENGINE_KEYS = Set.of("triggerId", "eventName", "eventId");

    private static final Map<String, Set<String>> AUDITED = new LinkedHashMap<>();

    static {
        // AudienceService: submitLead (~L1289), submitLeadV2 (~L1803), form-provider webhook (~L5001).
        // The person is `user` (UserDTO) on all three paths. There is NO `lead` key. userId /
        // leadUserId / phone / parentMobile are set by the first two paths only.
        AUDITED.put(WorkflowTriggerEvent.AUDIENCE_LEAD_SUBMISSION.name(), Set.of(
                "user", "userId", "leadUserId", "phone", "parentMobile", "responseId", "audience", "audienceId",
                "instituteId", "instituteName", "campaignName", "customFields", "submissionTime",
                "sendRespondentEmail", "respondentEmailRequests", "adminEmailRequests", "formProvider",
                // Set only by AudienceService.scheduleDestinationAutomations (a lead MOVED into the
                // list with "run destination automations" ticked): leadSource = "LEAD_MOVED".
                "leadSource", "fromAudienceId"));
        // StudentRegistrationManager ~L1200. `packageSessionIds` is a single id string despite the name.
        // membershipType is 'TRIAL' | 'PAID' | 'UNKNOWN' (no plan resolvable — admin/bulk/free
        // enrolment), and isTrial is false for UNKNOWN too, so conditions that must distinguish
        // the two happy flows gate on membershipType, not on isTrial being falsy.
        AUDITED.put(WorkflowTriggerEvent.LEARNER_BATCH_ENROLLMENT.name(), Set.of(
                "user", "packageSessionIds", "subOrg", "packageId", "packageName", "lmsEditExistingUser",
                "userPlanId", "isTrial", "membershipType"));
        // Step1Service ~L85 / LiveSessionWorkflowAsyncHelper ~L55.
        AUDITED.put(WorkflowTriggerEvent.LIVE_SESSION_CREATE.name(), Set.of(
                "liveSession", "createdBy"));
        // LearnerEnrollmentEntryService ~L170. `user` only when the account could be resolved.
        AUDITED.put(WorkflowTriggerEvent.ABANDONED_CART.name(), Set.of(
                "userId", "userPlanId", "packageSessionId", "packageSessionIds", "packageId", "packageName", "user",
                "enrollInviteId"));
        // PaymentLogService ~L1815 (no `user`) + RenewalPaymentService.emitRenewalEvent (adds renewal, user when resolvable).
        AUDITED.put(WorkflowTriggerEvent.PAYMENT_FAILED.name(), Set.of(
                "paymentLog", "userId", "userPlanId", "amount", "vendor", "enrollInviteId", "packageSessionIds",
                "renewal", "user"));
        // ReviewSubmittedWorkflowNotifier.context (catalogue_review). No `user`: visitors are anonymous.
        AUDITED.put(WorkflowTriggerEvent.REVIEW_SUBMITTED.name(), Set.of(
                "reviewId", "rating", "ratingStars", "reviewerName", "reviewText", "courseName", "city",
                "designation", "siteTag", "pageRoute", "reviewStatus", "submittedAt", "answers", "answersText"));
        // PackageSessionScheduler ~L165. No `user`.
        AUDITED.put(WorkflowTriggerEvent.MEMBERSHIP_EXPIRY.name(), Set.of(
                "userPlanId", "userId", "paymentPlanId", "enrollInviteId", "endDate", "daysToExpiry"));
        // FeeReminderService.runInstitute. Flat learner keys; payLink only when the learner portal and username are known.
        for (WorkflowTriggerEvent event : List.of(WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_DUE,
                WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_RED_LIST)) {
            AUDITED.put(event.name(), Set.of("userPlanId", "userId", "enrollInviteId", "dueDate", "daysToDue",
                    "daysOverdue", "stage", "step", "amount", "currency", "planName", "autopay",
                    "learnerName", "learnerEmail", "learnerMobile", "payLink"));
        }
        // ReturnReminderService.fire. Flat learner keys; courseName/packageSessionId null for a break on every course.
        AUDITED.put(WorkflowTriggerEvent.LEARNER_RETURN_REMINDER.name(), Set.of("userId", "packageSessionId",
                "courseName", "returnDate", "daysToReturn", "source", "statusLabel", "learnerName", "learnerEmail",
                "learnerMobile"));
        // AbsenceFollowupService (learnerContext / staffAlert). Flat learner keys; the message is ready-made.
        Set<String> absence = Set.of("followupId", "userId", "packageSessionId", "kind", "stage", "missedCount",
                "missedDates", "batchName", "nextClassTime", "learnerName", "learnerEmail", "learnerMobile",
                "templateKey", "messageSubject", "messageText", "messageHtml", "whatsappTemplate",
                "wa1", "wa2", "wa3", "wa4", "wa5", "wa6", "wa7", "wa8", "wa9", "wa10", "wa11", "wa12");
        AUDITED.put(WorkflowTriggerEvent.LEARNER_ABSENCE.name(), absence);
        Set<String> staffKeys = new java.util.HashSet<>(absence);
        staffKeys.addAll(Set.of("staffUserId", "staffName", "staffMobile", "staffEmail"));
        AUDITED.put(WorkflowTriggerEvent.LEARNER_ABSENCE_STAFF_ALERT.name(), Set.copyOf(staffKeys));
        // CommerceNotificationSender (commerce/notify/CommerceNotificationDispatcher.workflowContext).
        // customerPhone only for a proved phone, customerEmail only for a deliverable address,
        // userId and orderLink only when known; the trigger's own keys below.
        for (WorkflowTriggerEvent event : List.of(WorkflowTriggerEvent.ORDER_CONFIRMED,
                WorkflowTriggerEvent.COD_CONFIRMATION_NEEDED, WorkflowTriggerEvent.ORDER_DELIVERED,
                WorkflowTriggerEvent.ORDER_RTO, WorkflowTriggerEvent.POS_BILL_ISSUED)) {
            AUDITED.put(event.name(), commerceKeys(event == WorkflowTriggerEvent.ORDER_DELIVERED
                    || event == WorkflowTriggerEvent.ORDER_RTO ? Set.of("shipmentId") : Set.of()));
        }
        AUDITED.put(WorkflowTriggerEvent.ORDER_SHIPPED.name(), commerceKeys(Set.of(
                "shipmentId", "courier", "trackingNumber", "amountDue")));
        AUDITED.put(WorkflowTriggerEvent.ORDER_CANCELLED.name(), commerceKeys(Set.of("cancelReason")));
        AUDITED.put(WorkflowTriggerEvent.RETURN_APPROVED.name(), commerceKeys(Set.of("returnId", "returnNumber")));
        AUDITED.put(WorkflowTriggerEvent.REFUND_PROCESSED.name(), commerceKeys(Set.of(
                "refundId", "refundAmount", "refundMethod")));
    }

    /** The keys every commerce order trigger carries, plus its own. */
    private static Set<String> commerceKeys(Set<String> own) {
        Set<String> keys = new LinkedHashSet<>(List.of("orderId", "orderNumber", "trigger", "locale", "customerName",
                "customerPhone", "customerEmail", "userId", "orderTotal", "orderLink", "shopName"));
        keys.addAll(own);
        return Set.copyOf(keys);
    }

    /**
     * Keys emitted by {@code eventName}, plus {@link #ENGINE_KEYS}. Empty when the event is not
     * catalogued — callers must treat that as "unknown", not "none".
     */
    public Optional<Set<String>> knownKeys(String eventName) {
        if (eventName == null) return Optional.empty();
        Set<String> emitted = emittedKeys(eventName);
        if (emitted == null) return Optional.empty();
        Set<String> all = new LinkedHashSet<>(emitted);
        all.addAll(ENGINE_KEYS);
        return Optional.of(all);
    }

    /** Only the emitter's own keys (no engine keys), for display in the AI catalog. Null when unknown. */
    public Set<String> emittedKeys(String eventName) {
        Set<String> audited = AUDITED.get(eventName);
        if (audited != null) return audited;
        List<Map<String, String>> vars = catalogVars().get(eventName);
        if (vars == null) return null;
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, String> v : vars) keys.add(v.get("key"));
        return keys;
    }

    /** Every event this registry knows, in a stable order (audited first, then catalog events). */
    public Map<String, Set<String>> allKnown() {
        Map<String, Set<String>> out = new LinkedHashMap<>(AUDITED);
        for (String event : catalogVars().keySet()) {
            out.computeIfAbsent(event, this::emittedKeys);
        }
        return out;
    }

    /** First-level {@code #ctx['key']} references in a SpEL expression, in order of appearance. */
    public static Set<String> referencedCtxKeys(String expression) {
        Set<String> keys = new LinkedHashSet<>();
        if (expression == null) return keys;
        Matcher m = CTX_KEY.matcher(expression);
        while (m.find()) keys.add(m.group(1));
        return keys;
    }

    private Map<String, List<Map<String, String>>> catalogVars() {
        Map<String, List<Map<String, String>>> body = workflowCatalogController.getTriggerContextVariables().getBody();
        return body == null ? Map.of() : body;
    }
}
