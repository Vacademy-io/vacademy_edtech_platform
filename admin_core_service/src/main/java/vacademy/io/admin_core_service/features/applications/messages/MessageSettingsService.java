package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads and saves the messages of a process, all at once so that staff always see one consistent set. */
@Service
@RequiredArgsConstructor
public class MessageSettingsService {

    private static final int MAX_MESSAGES = 40;
    private static final int MAX_DAYS = 90;

    private final MessagePlanRepository plans;
    private final MessageRepository messages;
    private final MessageLog deliveries;
    private final MessageWhatsApp whatsApp;
    private final MessageSender sender;
    private final MessageValues values;
    private final DueMessages due;
    private final OnboardingStepRepository steps;
    private final AuthService authService;
    private final PlatformTransactionManager transactionManager;

    public MessageDtos.Settings read(OnboardingFlow flow) {
        MessagePlan saved = plans.findById(flow.getId()).orElse(null);
        MessagePlan plan = saved != null ? saved : fresh(flow);
        Map<String, MessageLog.Count> counts = deliveries.counts(flow.getId()).stream()
                .collect(Collectors.toMap(MessageLog.Count::messageId, Function.identity()));
        Set<String> stepIds = stepIds(flow.getId());
        List<MessageDtos.Item> items = messages.findByFlowIdAndStatusOrderByPosition(flow.getId(), Message.ACTIVE).stream()
                .filter(m -> m.getStepId() == null || stepIds.contains(m.getStepId()))
                .map(m -> item(plan, m, counts.get(m.getId()))).toList();
        return new MessageDtos.Settings(plan.getVersion(), saved != null, new MessageDtos.Plan(plan.getLanguage(), plan.getTimeZone(),
                plan.isInviteOn(), plan.isInviteEverybody(), plan.getInviteAfterDays(), plan.getInviteEveryDays(), plan.chosenStopStages(),
                plan.isInviteThenStaff()), items, whatsApp.provider(flow.getInstituteId()), due.openEnquiries(plan, Instant.now()));
    }

    private MessageDtos.Item item(MessagePlan plan, Message m, MessageLog.Count count) {
        if (m.isByWhatsapp()) whatsApp.ready(m, plan.getLanguage());
        return new MessageDtos.Item(m.getId(), m.getMoment(), m.getStepId(), m.getAfterDays(), m.isOn(), m.isByWhatsapp(), m.isByEmail(),
                m.getSubject(), m.getBody(), m.isByWhatsapp() ? whatsApp.status(m, plan.getLanguage()) : null,
                m.getWhatsappWaiting() != null && m.getWhatsappTemplate() != null,
                count == null ? 0 : count.sent(), count == null ? 0 : count.failed());
    }

    /** The wording is sent to WhatsApp for approval after the save is kept, and only once a message is switched on. */
    public MessageDtos.Settings save(OnboardingFlow flow, MessageDtos.Save request, String userId) {
        boolean canAsk = whatsApp.canAsk(flow.getInstituteId());
        List<Message> toAsk = new TransactionTemplate(transactionManager).execute(t -> store(flow, request, userId, canAsk));
        String language = request.plan().language();
        toAsk.forEach(m -> whatsApp.ask(m, language, userId));
        return read(flow);
    }

    private List<Message> store(OnboardingFlow flow, MessageDtos.Save request, String userId, boolean canAsk) {
        MessagePlan plan = plans.findById(flow.getId()).orElseGet(() -> fresh(flow));
        if (plan.getVersion() != request.version()) {
            throw new InvalidRequestException("Somebody else changed these messages. Open the page again to see their changes.");
        }
        apply(plan, request.plan());
        plan.setVersion(plan.getVersion() + 1);
        plan.setUpdatedByUserId(userId);
        plan.setUpdatedAt(new Date());
        plans.saveAndFlush(plan);

        List<MessageDtos.Item> items = request.messages() == null ? List.of() : request.messages();
        if (items.size() > MAX_MESSAGES) throw new InvalidRequestException("A process can have at most " + MAX_MESSAGES + " messages");
        Map<String, Message> existing = messages.findByFlowIdAndStatusOrderByPosition(flow.getId(), Message.ACTIVE).stream()
                .collect(Collectors.toMap(Message::getId, Function.identity()));
        Set<String> stepIds = stepIds(flow.getId());
        List<Message> kept = new ArrayList<>();
        for (MessageDtos.Item item : items) {
            Message m = item.id() == null ? new Message() : existing.remove(item.id());
            if (m == null) throw new ResourceNotFoundException("Message not found");
            apply(m, item, flow, stepIds);
            m.setPosition(kept.size());
            if (m.isOn() && m.isByWhatsapp() && canAsk) {
                String name = MessageTexts.templateName(plan.getLanguage(), MessageWhatsApp.category(m.getMoment()), m.getBody());
                m.setWhatsappWaiting(name.equals(m.getWhatsappTemplate()) ? null : name);
            }
            kept.add(messages.save(m));
        }
        existing.values().forEach(gone -> gone.setStatus(Message.DELETED));
        messages.flush();
        return kept.stream().filter(m -> m.isOn() && m.isByWhatsapp() && m.getWhatsappWaiting() != null).toList();
    }

    private static void apply(MessagePlan plan, MessageDtos.Plan to) {
        if (to == null || to.language() == null || !to.language().matches("[a-z]{2}")) throw new InvalidRequestException("Choose a language");
        requireDays(to.inviteAfterDays(), 0);
        requireDays(to.inviteEveryDays(), 1);
        plan.setLanguage(to.language());
        if (StringUtils.hasText(to.timeZone()) && ZoneId.getAvailableZoneIds().contains(to.timeZone())) plan.setTimeZone(to.timeZone());
        if (to.inviteOn() && !plan.isInviteOn()) plan.setInviteOnSince(new Date());
        plan.setInviteOn(to.inviteOn());
        plan.setInviteEverybody(to.inviteEverybody());
        plan.setInviteAfterDays(to.inviteAfterDays());
        plan.setInviteEveryDays(to.inviteEveryDays());
        plan.setInviteStopStages(to.inviteStopStages() == null ? null : to.inviteStopStages().stream()
                .filter(StringUtils::hasText).filter(s -> !s.contains(",")).distinct().collect(Collectors.joining(",")));
        plan.setInviteThenStaff(to.inviteThenStaff());
    }

    private static void apply(Message m, MessageDtos.Item item, OnboardingFlow flow, Set<String> stepIds) {
        if (item.moment() == null || (m.getMoment() != null && m.getMoment() != item.moment())) throw new InvalidRequestException("Choose when the message goes");
        if (item.moment() == Moment.STEP && !stepIds.contains(Objects.toString(item.stepId(), ""))) {
            throw new InvalidRequestException("\"" + item.subject() + "\" is about a step that is not in this process");
        }
        if (item.on() && !item.byWhatsapp() && !item.byEmail()) {
            throw new InvalidRequestException("\"" + item.subject() + "\": choose WhatsApp, email or both");
        }
        requireDays(item.afterDays(), 0);
        MessageTexts.check(item.moment(), item.subject(), item.body(), item.byWhatsapp());
        // Also when it now goes sooner or later: people who are past the new day already are left alone.
        if (item.on() && (!m.isOn() || m.getAfterDays() != item.afterDays())) m.setOnSince(new Date());
        m.setFlowId(flow.getId());
        m.setInstituteId(flow.getInstituteId());
        m.setMoment(item.moment());
        m.setStepId(item.moment() == Moment.STEP ? item.stepId() : null);
        m.setAfterDays(item.afterDays());
        m.setOn(item.on());
        m.setByWhatsapp(item.byWhatsapp());
        m.setByEmail(item.byEmail());
        m.setSubject(item.subject().trim());
        m.setBody(item.body().trim());
    }

    private static void requireDays(int days, int least) {
        if (days < least || days > MAX_DAYS) throw new InvalidRequestException("Days must be between " + least + " and " + MAX_DAYS);
    }

    /** To the phone or address of whoever asks, with example values. Never to a family. */
    public MessageDtos.TestResult test(OnboardingFlow flow, String messageId, String channel, String userId) {
        MessagePlan plan = plans.findById(flow.getId()).orElseThrow(() -> new InvalidRequestException("Save the messages first"));
        Message message = messages.findById(messageId).filter(m -> m.getFlowId().equals(flow.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Message not found"));
        UserDTO me = authService.getUsersFromAuthServiceByUserIds(List.of(userId)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Your account was not found"));
        MessageSender.Contact to = new MessageSender.Contact(me.getMobileNumber(), me.getEmail());
        Map<String, String> sample = values.sample(plan);
        if (MessageSender.EMAIL.equals(channel)) {
            if (!to.hasEmail()) return new MessageDtos.TestResult(channel, false, null, "Your account has no email address");
            return result(sender.byEmail(message, to, sample), me.getEmail());
        }
        if (!to.hasPhone()) return new MessageDtos.TestResult(MessageSender.WHATSAPP, false, null, "Your account has no phone number");
        MessageWhatsApp.Wording wording = whatsApp.ready(message, plan.getLanguage());
        if (wording == null) return new MessageDtos.TestResult(MessageSender.WHATSAPP, false, null, "WhatsApp has not approved this message yet");
        return result(sender.byWhatsApp(message, wording, plan.getLanguage(), to, sample), me.getMobileNumber());
    }

    private static MessageDtos.TestResult result(MessageSender.Result r, String to) {
        return new MessageDtos.TestResult(r.channel(), r.sent(), to, r.error());
    }

    private Set<String> stepIds(String flowId) {
        return steps.findByFlowIdAndStatusOrderByStepOrderAsc(flowId, "ACTIVE").stream().map(OnboardingStep::getId).collect(Collectors.toSet());
    }

    private static MessagePlan fresh(OnboardingFlow flow) {
        MessagePlan plan = new MessagePlan();
        plan.setFlowId(flow.getId());
        plan.setInstituteId(flow.getInstituteId());
        return plan;
    }
}
