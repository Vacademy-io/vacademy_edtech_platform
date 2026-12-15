package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.entity.LeadFollowup;
import vacademy.io.admin_core_service.features.audience.repository.LeadFollowupRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.payment.OnboardingPaymentService;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Sends what is due for one process. Every message is claimed before it is sent, so nothing goes out twice. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageRunner {

    static final int OPENS = 9;
    static final int CLOSES = 20;
    static final int AT_ONCE = 100;

    private final MessageRepository messages;
    private final MessagePlanRepository plans;
    private final DueMessages due;
    private final MessageLog deliveries;
    private final MessageSender sender;
    private final MessageWhatsApp whatsApp;
    private final MessageValues values;
    private final AuthService authService;
    private final OnboardingStepInstanceRepository stepInstances;
    private final OnboardingStepRepository steps;
    private final OnboardingStepInstanceService stepService;
    private final OnboardingPaymentService payments;
    private final LeadFollowupRepository followups;
    private final UserLeadProfileRepository profiles;

    /** Between nine in the morning and eight in the evening, where the institute is. */
    static boolean isDaytime(MessagePlan plan, Instant now) {
        int hour = now.atZone(plan.zone()).getHour();
        return hour >= OPENS && hour < CLOSES;
    }

    public void run(MessagePlan plan, Instant now) {
        if (!isDaytime(plan, now)) return;
        List<Message> on = messages.findByFlowIdAndStatusOrderByPosition(plan.getFlowId(), Message.ACTIVE).stream()
                .filter(Message::isOn).toList();
        Map<String, Message> byId = on.stream().collect(Collectors.toMap(Message::getId, Function.identity()));
        Set<String> reminded = new HashSet<>();
        if (plan.isInviteOn()) invite(plan, byId, reminded, now);
        Set<Moment> used = on.stream().map(Message::getMoment).collect(Collectors.toSet());
        if (used.contains(Moment.STEP)) due.steps(plan, now, AT_ONCE * 5).forEach(d -> aboutRun(plan, byId.get(d.messageId()), d, reminded));
        if (used.contains(Moment.OFFER_EXPIRING)) due.expiringOffers(plan, now, AT_ONCE).forEach(d -> aboutRun(plan, byId.get(d.messageId()), d, reminded));
        if (used.contains(Moment.ADMITTED)) due.admitted(plan, now, AT_ONCE).forEach(d -> aboutRun(plan, byId.get(d.messageId()), d, reminded));
    }

    private void invite(MessagePlan plan, Map<String, Message> byId, Set<String> reminded, Instant now) {
        List<String> byWhatsApp = new ArrayList<>();
        List<String> byEmail = new ArrayList<>();
        for (Message m : byId.values()) {
            if (m.getMoment() != Moment.INVITE) continue;
            if (m.isByWhatsapp() && whatsApp.ready(m, plan.getLanguage()) != null) byWhatsApp.add(m.getId());
            // While the WhatsApp wording waits for approval the email goes: an invitation that waits is no use to anybody.
            if (m.isByEmail()) byEmail.add(m.getId());
        }
        if (!byWhatsApp.isEmpty() || !byEmail.isEmpty()) {
            for (DueMessages.Enquiry e : named(due.invitations(plan, byWhatsApp, byEmail, now, AT_ONCE))) {
                Message message = byId.get(e.messageId());
                if (message == null || !reminded.add(e.userId())) continue;
                deliver(plan, message, e.subjectKey(), e.userId(), id -> send(id, plan, message,
                        new MessageSender.Contact(e.phone(), e.email()), values.forEnquiry(plan, e)));
            }
        }
        if (plan.isInviteThenStaff()) {
            String staffMessage = "STAFF:" + plan.getFlowId();
            due.unanswered(plan, staffMessage, now, AT_ONCE).forEach(e -> handToStaff(plan, staffMessage, e, now));
        }
    }

    /** Most enquiries have the name on the account only. */
    private List<DueMessages.Enquiry> named(List<DueMessages.Enquiry> enquiries) {
        List<String> nameless = enquiries.stream().filter(e -> !StringUtils.hasText(e.name())).map(DueMessages.Enquiry::userId).distinct().toList();
        if (nameless.isEmpty()) return enquiries;
        Map<String, String> names = authService.getUsersFromAuthServiceByUserIds(nameless).stream()
                .filter(u -> StringUtils.hasText(u.getFullName())).collect(Collectors.toMap(UserDTO::getId, UserDTO::getFullName, (a, b) -> a));
        return enquiries.stream().map(e -> StringUtils.hasText(e.name()) ? e : new DueMessages.Enquiry(e.messageId(), e.responseId(),
                e.intakeId(), e.subjectKey(), e.userId(), names.get(e.userId()), e.phone(), e.email())).toList();
    }

    private void aboutRun(MessagePlan plan, Message message, DueMessages.Step d, Set<String> reminded) {
        if (message == null || (message.isReminder() && reminded.contains(d.userId()))) return;
        try {
            String payLink = null;
            if (message.getMoment() == Moment.STEP) {
                OnboardingStepInstance si = stepInstances.findById(d.stepInstanceId()).orElse(null);
                OnboardingStep step = si == null ? null : steps.findById(si.getStepId()).orElse(null);
                if (step == null || !stepService.waitsOnFamily(si, step)) return;
                if (OnboardingStepTypeEnum.PAYMENT.name().equalsIgnoreCase(step.getStepType())) {
                    payLink = payments.view(si.getId(), false).getPaymentLink();
                }
            }
            if (message.isReminder()) reminded.add(d.userId());
            tell(plan, message, d.subjectKey(), d.userId(), d.runId(), payLink, d.lastDay());
        } catch (Exception e) {
            log.warn("admission_messages.skipped messageId={} subject={}: {}", message.getId(), d.subjectKey(), e.getMessage());
        }
    }

    private void tell(MessagePlan plan, Message message, String subjectKey, String userId, String runId, String payLink, LocalDate lastDay) {
        deliver(plan, message, subjectKey, userId, id -> {
            UserDTO user = authService.getUsersFromAuthServiceByUserIds(List.of(userId)).stream().findFirst().orElse(null);
            if (user == null) return new MessageSender.Result(null, false, "This person has no account");
            // They sign in from the link with a code, which needs the role. Staff may have started this for them.
            authService.addRolesToUserInternal(userId, List.of("STUDENT"), plan.getInstituteId());
            return send(id, plan, message, new MessageSender.Contact(user.getMobileNumber(), user.getEmail()),
                    values.forRun(plan, runId, userId, user.getFullName(), payLink, lastDay));
        });
    }

    /** Right away, when staff made an offer. @return false when this process has no message of its own for it */
    public boolean offerMade(String flowId, String choiceId, String runId, String userId, LocalDate until) {
        MessagePlan plan = plans.findById(flowId).orElse(null);
        if (plan == null) return false;
        Message message = messages.findByFlowIdAndStatusOrderByPosition(flowId, Message.ACTIVE).stream()
                .filter(m -> m.isOn() && m.getMoment() == Moment.OFFER).findFirst().orElse(null);
        if (message == null || deliveries.isPaused(flowId, userId)) return message != null;
        // The same course may be offered again after a change of mind, so the moment is part of what it is about.
        tell(plan, message, choiceId + ":" + Instant.now().getEpochSecond() / 60, userId, runId, null, until);
        return true;
    }

    private MessageSender.Result send(String id, MessagePlan plan, Message message, MessageSender.Contact to, Map<String, String> filled) {
        deliveries.titled(id, MessageTexts.fill(message.getSubject(), filled));
        return sender.send(message, plan.getLanguage(), to, filled);
    }

    private void deliver(MessagePlan plan, Message message, String subjectKey, String userId, Function<String, MessageSender.Result> send) {
        String id = deliveries.claim(plan, message.getId(), message.getMoment(), subjectKey, userId, message.getSubject());
        if (id == null) return;
        MessageSender.Result result;
        try {
            result = send.apply(id);
        } catch (Exception e) {
            log.warn("admission_messages.not_sent messageId={} subject={}: {}", message.getId(), subjectKey, e.getMessage());
            result = new MessageSender.Result(null, false, "Could not be sent");
        }
        deliveries.done(id, result);
    }

    /** One follow-up for the lead's counsellor. Nobody is asked twice, nor where a follow-up is open already. */
    private void handToStaff(MessagePlan plan, String staffMessage, DueMessages.Enquiry e, Instant now) {
        String id = deliveries.claim(plan, staffMessage, Moment.INVITE, e.subjectKey(), e.userId(), null);
        if (id == null) return;
        boolean open = !followups.findByAudienceResponseIdInAndIsClosedFalse(List.of(e.responseId())).isEmpty();
        if (!open) {
            String counsellor = profiles.findByUserIdAndInstituteId(e.userId(), plan.getInstituteId())
                    .map(p -> p.getAssignedCounselorId()).orElse(plan.getUpdatedByUserId());
            followups.save(LeadFollowup.builder().audienceResponseId(e.responseId()).instituteId(plan.getInstituteId())
                    .createdBy(counsellor).scheduleTime(Timestamp.from(now))
                    .content("Was invited to apply several times and has not applied. Please call.").build());
        }
        deliveries.done(id, new MessageSender.Result(MessageLog.STAFF, true, null));
    }
}
