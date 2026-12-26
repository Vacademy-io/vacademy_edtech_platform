package vacademy.io.admin_core_service.features.applications.messages;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.repository.LeadFollowupRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.payment.OnboardingPaymentService;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MessageRunnerTest {

    /** Eleven thirty in the morning in India. */
    private static final Instant MORNING = Instant.parse("2026-12-15T06:00:00Z");

    private final MessageRepository messages = mock(MessageRepository.class);
    private final MessagePlanRepository plans = mock(MessagePlanRepository.class);
    private final DueMessages due = mock(DueMessages.class);
    private final MessageLog deliveries = mock(MessageLog.class);
    private final MessageSender sender = mock(MessageSender.class);
    private final MessageWhatsApp whatsApp = mock(MessageWhatsApp.class);
    private final MessageValues values = mock(MessageValues.class);
    private final AuthService auth = mock(AuthService.class);
    private final OnboardingStepInstanceRepository stepInstances = mock(OnboardingStepInstanceRepository.class);
    private final OnboardingStepRepository steps = mock(OnboardingStepRepository.class);
    private final OnboardingStepInstanceService stepService = mock(OnboardingStepInstanceService.class);
    private final LeadFollowupRepository followups = mock(LeadFollowupRepository.class);
    private final MessageRunner runner = new MessageRunner(messages, plans, due, deliveries, sender, whatsApp, values, auth, stepInstances, steps,
            stepService, mock(OnboardingPaymentService.class), followups, mock(UserLeadProfileRepository.class));

    private final MessagePlan plan = new MessagePlan();
    private final Message invite = message("inv", Moment.INVITE, 0);

    private static Message message(String id, Moment moment, int afterDays) {
        Message m = new Message();
        m.setId(id);
        m.setMoment(moment);
        m.setAfterDays(afterDays);
        m.setOn(true);
        m.setByEmail(true);
        m.setSubject("S");
        return m;
    }

    private static DueMessages.Enquiry enquiry(String user) {
        return new DueMessages.Enquiry("inv", "lead-" + user, "in", user + ":in", user, "Asha", null, "a@b.c");
    }

    @BeforeEach
    void setUp() {
        plan.setFlowId("f");
        plan.setInstituteId("inst");
        plan.setInviteOn(true);
        has(invite);
        when(deliveries.claim(any(), any(), any(), any(), any(), any())).thenReturn("d");
        when(sender.send(any(), any(), any(), any())).thenReturn(new MessageSender.Result("EMAIL", true, null));
        when(auth.getUsersFromAuthServiceByUserIds(any())).thenReturn(List.of(new UserDTO()));
    }

    private void has(Message... on) {
        when(messages.findByFlowIdAndStatusOrderByPosition("f", Message.ACTIVE)).thenReturn(List.of(on));
    }

    private void invites(String... users) {
        when(due.invitations(any(), anyCollection(), anyCollection(), any(), anyInt()))
                .thenReturn(java.util.Arrays.stream(users).map(MessageRunnerTest::enquiry).toList());
    }

    @Test
    void nothingGoesAtNightWhereTheInstituteIs() {
        runner.run(plan, Instant.parse("2026-12-15T15:00:00Z"));
        verifyNoInteractions(due, sender);
        plan.setTimeZone("America/New_York");
        assertThat(MessageRunner.isDaytime(plan, Instant.parse("2026-12-15T15:00:00Z"))).isTrue();
        assertThat(MessageRunner.isDaytime(plan, MORNING)).isFalse();
    }

    @Test
    void whatSomebodyElseClaimedIsNotSent() {
        invites("u1", "u2");
        when(deliveries.claim(any(), any(), any(), eq("u1:in"), any(), any())).thenReturn(null);
        runner.run(plan, MORNING);
        verify(sender, times(1)).send(any(), any(), any(), any());
        verify(deliveries).done("d", new MessageSender.Result("EMAIL", true, null));
    }

    @Test
    void aMessageThatCannotBeFilledInDoesNotStopTheRest() {
        invites("u1", "u2");
        when(values.forEnquiry(plan, enquiry("u1"))).thenThrow(new IllegalStateException());
        when(values.forEnquiry(plan, enquiry("u2"))).thenReturn(Map.of());
        runner.run(plan, MORNING);
        verify(deliveries).done("d", new MessageSender.Result(null, false, "Could not be sent"));
        verify(sender, times(1)).send(any(), any(), any(), any());
    }

    @Test
    void theNameComesFromTheAccountWhenTheEnquiryHasNone() {
        DueMessages.Enquiry nameless = new DueMessages.Enquiry("inv", "lead", "in", "u9:in", "u9", " ", null, "a@b.c");
        when(due.invitations(any(), anyCollection(), anyCollection(), any(), anyInt())).thenReturn(List.of(nameless));
        UserDTO account = new UserDTO();
        account.setId("u9");
        account.setFullName("Ravi Kumar");
        when(auth.getUsersFromAuthServiceByUserIds(List.of("u9"))).thenReturn(List.of(account));
        runner.run(plan, MORNING);
        verify(values).forEnquiry(eq(plan), org.mockito.ArgumentMatchers.argThat(e -> "Ravi Kumar".equals(e.name())));
    }

    @Test
    void noInvitationsWhileTheyAreSwitchedOff() {
        plan.setInviteOn(false);
        runner.run(plan, MORNING);
        verifyNoInteractions(due);
    }

    @Test
    void aStepThatWaitsForStaffIsNotChasedAndOneFamilyGetsOneReminder() {
        Message opened = message("now", Moment.STEP, 0);
        Message later = message("later", Moment.STEP, 2);
        Message muchLater = message("much", Moment.STEP, 2);
        has(opened, later, muchLater);
        plan.setInviteOn(false);
        when(due.steps(any(), any(), anyInt())).thenReturn(List.of(step("now", "si"), step("later", "si"), step("much", "si"), step("later", "staff")));
        OnboardingStep step = new OnboardingStep();
        step.setStepType("FORM");
        when(steps.findById(any())).thenReturn(Optional.of(step));
        for (String id : List.of("si", "staff")) {
            OnboardingStepInstance si = new OnboardingStepInstance();
            si.setId(id);
            when(stepInstances.findById(id)).thenReturn(Optional.of(si));
            when(stepService.waitsOnFamily(si, step)).thenReturn(id.equals("si"));
        }
        runner.run(plan, MORNING);
        verify(sender).send(eq(opened), any(), any(), any());
        verify(sender).send(eq(later), any(), any(), any());
        verify(sender, times(2)).send(any(), any(), any(), any());
    }

    private static DueMessages.Step step(String message, String stepInstance) {
        return new DueMessages.Step(message, stepInstance, "u-" + stepInstance, stepInstance, "run", null);
    }

    @Test
    void staffAreAskedOnceAndNotWhereAFollowUpIsOpen() {
        invites();
        when(due.unanswered(any(), any(), any(), anyInt())).thenReturn(List.of(enquiry("u1")));
        runner.run(plan, MORNING);
        verify(followups).save(any());
        when(deliveries.claim(any(), eq("STAFF:f"), any(), any(), any(), any())).thenReturn(null);
        runner.run(plan, MORNING);
        verify(followups, times(1)).save(any());
    }

    @Test
    void anOfferFallsBackToTheUsualEmailOnlyWithoutAMessageOfItsOwn() {
        assertThat(runner.offerMade("f", "c", "run", "u", null)).isFalse();
        when(plans.findById("f")).thenReturn(Optional.of(plan));
        assertThat(runner.offerMade("f", "c", "run", "u", null)).isFalse();
        has(message("offer", Moment.OFFER, 0));
        assertThat(runner.offerMade("f", "c", "run", "u", null)).isTrue();
        verify(sender).send(any(), any(), any(), any());
        when(deliveries.isPaused("f", "u")).thenReturn(true);
        assertThat(runner.offerMade("f", "c", "run", "u", null)).isTrue();
        verify(sender, times(1)).send(any(), any(), any(), any());
    }
}
