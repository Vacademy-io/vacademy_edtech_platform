package vacademy.io.admin_core_service.features.onboarding.payment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.event.InvoicePaidEvent;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.one_off_due.entity.OneOffDue;
import vacademy.io.admin_core_service.features.one_off_due.repository.OneOffDueRepository;
import vacademy.io.admin_core_service.features.one_off_due.service.OneOffDueService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OnboardingPaymentStepTest {

    @Mock OneOffDueService oneOffDueService;
    @Mock OneOffDueRepository oneOffDueRepository;
    @Mock InvoiceRepository invoiceRepository;
    @Mock InvoiceService invoiceService;
    @Mock OnboardingStepInstanceRepository stepInstanceRepository;
    @Mock OnboardingInstanceRepository instanceRepository;
    @Mock OnboardingStepRepository stepRepository;
    @Mock OnboardingStepInstanceService stepInstanceService;
    @Mock PlatformTransactionManager transactionManager;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock ObjectProvider<OnboardingPaymentService> provider;

    OnboardingPaymentService service;
    PaymentStepTypeHandler handler;
    final OnboardingStep step = OnboardingStep.builder().id("s").stepName("Registration fee").stepType("PAYMENT")
            .stepTypeConfig("{\"amount\":\"1500\",\"due_in_days\":3}").build();
    final OnboardingStepInstance si = OnboardingStepInstance.builder().id("si").stepId("s")
            .onboardingInstanceId("oi").status("IN_PROGRESS").build();
    final List<OneOffDue> charges = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new OnboardingPaymentService(oneOffDueService, oneOffDueRepository, invoiceRepository, invoiceService,
                stepInstanceRepository, instanceRepository, stepRepository, stepInstanceService, transactionManager);
        handler = new PaymentStepTypeHandler(provider, eventPublisher);
        when(provider.getObject()).thenReturn(service);
        when(stepInstanceRepository.findByIdForUpdate("si")).thenReturn(Optional.of(si));
        when(stepInstanceRepository.findById("si")).thenReturn(Optional.of(si));
        when(stepRepository.findById("s")).thenReturn(Optional.of(step));
        when(instanceRepository.findById("oi")).thenReturn(Optional.of(
                OnboardingInstance.builder().id("oi").instituteId("inst").subjectUserId("applicant").build()));
        when(oneOffDueRepository.findByInstituteIdAndSourceTypeAndSourceId("inst", "ONBOARDING_STEP", "si"))
                .thenReturn(charges);
    }

    private OneOffDue charge(String id, String invoiceStatus) {
        OneOffDue due = new OneOffDue();
        due.setId(id);
        due.setInstituteId("inst");
        due.setInvoiceId("inv-" + id);
        due.setSourceId("si");
        due.setTitle("Registration fee");
        due.setAmount(new BigDecimal("1500.00"));
        due.setDueDate(LocalDate.now());
        due.setCreatedAt(LocalDateTime.now().plusSeconds(charges.size()));
        charges.add(due);
        Invoice invoice = new Invoice();
        invoice.setId("inv-" + id);
        invoice.setStatus(invoiceStatus);
        when(invoiceRepository.findById("inv-" + id)).thenReturn(Optional.of(invoice));
        return due;
    }

    @Test
    void reachingTheStepRaisesTheFeeOnce() {
        service.on(new PaymentStepEntered("si"));
        verify(oneOffDueService).createForOnboardingStep("inst", "applicant", new BigDecimal("1500"),
                LocalDate.now().plusDays(3), "Registration fee", "si", null);

        charge("a", "PENDING_PAYMENT");
        service.refresh("si");
        verify(oneOffDueService).createForOnboardingStep(any(), any(), any(), any(), any(), any(), any());
        verify(stepInstanceService, never()).completeStep(any(), any(), any(), any());
    }

    /** Staff cancelled it on purpose, so opening the screen again must not bring it back. */
    @Test
    void aCancelledFeeIsNotRaisedAgainByItself() {
        charge("a", "REJECTED");
        service.refresh("si");
        verify(oneOffDueService, never()).createForOnboardingStep(any(), any(), any(), any(), any(), any(), any());
        assertThat(service.view("si", true).getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void payingFinishesTheStep() {
        OneOffDue due = charge("a", "PAID");
        when(oneOffDueRepository.findByInvoiceIdAndSourceType("inv-a", "ONBOARDING_STEP")).thenReturn(List.of(due));
        service.on(new InvoicePaidEvent("inv-a", "inst"));
        verify(stepInstanceService).completeStep("si", Map.of(), "ADMIN", OnboardingStepInstanceService.AUTO_COMPLETE_ACTOR);
    }

    @Test
    void aFinishedStepIsLeftAlone() {
        charge("a", "PAID");
        si.setStatus("COMPLETED");
        service.refresh("si");
        verify(stepInstanceService, never()).completeStep(any(), any(), any(), any());
    }

    @Test
    void aFailureToRaiseNeverReachesTheCaller() {
        doThrow(new RuntimeException("no account")).when(oneOffDueService)
                .createForOnboardingStep(any(), any(), any(), any(), any(), any(), any());
        service.refresh("si");
        assertThat(service.view("si", false).getStatus()).isEqualTo("PREPARING");
    }

    @Test
    void anUnpaidFeeCannotBeCompletedByHand() {
        charge("a", "PENDING_PAYMENT");
        assertThatThrownBy(() -> handler.onSubmit(si, step, Map.of(), "ADMIN", "u", true))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void staffWaiveWithAReasonAndTheInvoiceIsCancelled() {
        OneOffDue due = charge("a", "PENDING_PAYMENT");
        assertThatThrownBy(() -> handler.onSubmit(si, step, Map.of("waive", true), "ADMIN", "u", true))
                .isInstanceOf(InvalidRequestException.class);
        assertThat(handler.onSubmit(si, step, Map.of("waive", true, "reason", "Staff child"), "COUNSELLOR", "u", true))
                .isEqualTo(OnboardingStepInstanceStatus.COMPLETED);
        verify(oneOffDueService).cancelForOnboardingStep(due, "Waived: Staff child", "u");
        assertThat(si.getSkipReason()).isEqualTo("Staff child");
    }

    @Test
    void aStudentOrParentCannotWaive() {
        charge("a", "PENDING_PAYMENT");
        for (String role : List.of("STUDENT", "PARENT")) {
            assertThatThrownBy(() -> handler.onSubmit(si, step, Map.of("waive", "true", "reason", "x"), role, "u", true))
                    .isInstanceOf(ForbiddenException.class);
        }
        verify(oneOffDueService, never()).cancelForOnboardingStep(any(), anyString(), anyString());
    }

    @Test
    void changingTheFeeReplacesTheUnpaidOneButNeverAPaidOne() {
        OneOffDue old = charge("a", "PENDING_PAYMENT");
        service.change("si", new BigDecimal("900"), null, "u");
        verify(oneOffDueService).cancelForOnboardingStep(old, "Fee changed", "u");
        verify(oneOffDueService).createForOnboardingStep(eq("inst"), eq("applicant"), eq(new BigDecimal("900")),
                any(), any(), eq("si"), eq("u"));

        charge("b", "PAID");
        assertThatThrownBy(() -> service.change("si", new BigDecimal("800"), null, "u"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void skippingCancelsTheFee() {
        OneOffDue due = charge("a", "PENDING_PAYMENT");
        handler.onSkip(si, step, "not needed", "u");
        verify(oneOffDueService).cancelForOnboardingStep(due, "Skipped: not needed", "u");
    }

    @Test
    void configNeedsARealAmount() {
        PaymentStepConfig.requireValid(Map.of("amount", 500));
        for (Object bad : new Object[]{"", "0", "-5", "12.345", "abc"}) {
            assertThatThrownBy(() -> PaymentStepConfig.requireValid(Map.of("amount", bad)))
                    .isInstanceOf(InvalidRequestException.class);
        }
        assertThatThrownBy(() -> PaymentStepConfig.requireValid(null)).isInstanceOf(InvalidRequestException.class);
    }
}
