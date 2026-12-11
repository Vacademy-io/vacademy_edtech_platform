package vacademy.io.admin_core_service.features.onboarding.payment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.event.InvoicePaidEvent;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.one_off_due.entity.OneOffDue;
import vacademy.io.admin_core_service.features.one_off_due.repository.OneOffDueRepository;
import vacademy.io.admin_core_service.features.one_off_due.service.OneOffDueRules;
import vacademy.io.admin_core_service.features.one_off_due.service.OneOffDueService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The money side of a payment step: one extra charge (one_off_due, so an ordinary invoice) tied
 * to the step instance. Raised when the person arrives, and the step finishes when the invoice is
 * paid, whether online or recorded by staff.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingPaymentService {

    private final OneOffDueService oneOffDueService;
    private final OneOffDueRepository oneOffDueRepository;
    private final InvoiceRepository invoiceRepository;
    private final InvoiceService invoiceService;
    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final OnboardingStepInstanceService stepInstanceService;
    private final PlatformTransactionManager transactionManager;

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(PaymentStepEntered event) {
        refresh(event.stepInstanceId());
    }

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(InvoicePaidEvent event) {
        for (OneOffDue due : oneOffDueRepository.findByInvoiceIdAndSourceType(
                event.invoiceId(), OneOffDue.SOURCE_ONBOARDING_STEP)) {
            refresh(due.getSourceId());
        }
    }

    /** Safety net for a restart between a payment and its signal. */
    @Scheduled(cron = "${onboarding.payment-refresh.cron:35 */10 * * * *}")
    @SchedulerLock(name = "OnboardingPaymentRefresh", lockAtMostFor = "PT9M", lockAtLeastFor = "PT30S")
    public void refreshMissed() {
        stepInstanceRepository.findPaymentStepsToRefresh().forEach(this::refresh);
    }

    /** Raises the fee if it is missing and finishes the step if it is paid. Never throws. */
    public void refresh(String stepInstanceId) {
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> bringUpToDate(stepInstanceId));
        } catch (Exception e) {
            log.warn("onboarding.payment_refresh_failed stepInstanceId={}: {}", stepInstanceId, e.getMessage(), e);
        }
    }

    void bringUpToDate(String stepInstanceId) {
        OnboardingStepInstance si = stepInstanceRepository.findByIdForUpdate(stepInstanceId).orElse(null);
        if (si == null || !OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(si.getStatus())) return;
        List<OneOffDue> charges = charges(si);
        if (charges.isEmpty()) {
            OnboardingStep step = step(si);
            PaymentStepConfig config = PaymentStepConfig.of(step);
            raise(si, config, config.amount(), LocalDate.now().plusDays(config.dueInDays()), null);
        } else if (charges.stream().anyMatch(this::paid)) {
            stepInstanceService.completeStep(stepInstanceId, Map.of(), OnboardingRoleKey.ADMIN.name(),
                    OnboardingStepInstanceService.AUTO_COMPLETE_ACTOR);
        }
    }

    /** Replaces an unpaid (or cancelled) fee with another amount or date for this one person. */
    @Transactional
    public void change(String stepInstanceId, BigDecimal amount, LocalDate dueDate, String actorUserId) {
        PaymentStepConfig.requireValidAmount(amount);
        OnboardingStepInstance si = stepInstanceRepository.findByIdForUpdate(stepInstanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        if (!OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(si.getStatus())) {
            throw new InvalidRequestException("This step is already finished, so the fee cannot be changed.");
        }
        List<OneOffDue> charges = charges(si);
        if (charges.stream().anyMatch(this::paid)) {
            throw new InvalidRequestException("This fee is already paid, so it cannot be changed.");
        }
        charges.stream().filter(this::due)
                .forEach(d -> oneOffDueService.cancelForOnboardingStep(d, "Fee changed", actorUserId));
        raise(si, PaymentStepConfig.of(step(si)), amount,
                dueDate != null ? dueDate : LocalDate.now().plusDays(PaymentStepConfig.of(step(si)).dueInDays()),
                actorUserId);
    }

    @Transactional
    public void cancelOpenCharges(String stepInstanceId, String reason, String actorUserId) {
        stepInstanceRepository.findByIdForUpdate(stepInstanceId).ifPresent(si -> charges(si).stream()
                .filter(this::due)
                .forEach(d -> oneOffDueService.cancelForOnboardingStep(d, reason, actorUserId)));
    }

    public boolean isPaid(String stepInstanceId) {
        return stepInstanceRepository.findById(stepInstanceId)
                .map(si -> charges(si).stream().anyMatch(this::paid)).orElse(false);
    }

    public OnboardingPaymentDTO view(String stepInstanceId, boolean canManage) {
        OnboardingStepInstance si = stepInstanceRepository.findById(stepInstanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        OnboardingStep step = step(si);
        if (!OnboardingStepTypeEnum.PAYMENT.name().equalsIgnoreCase(step.getStepType())) {
            throw new InvalidRequestException("This is not a payment step.");
        }
        PaymentStepConfig config = PaymentStepConfig.of(step);
        List<OneOffDue> charges = charges(si);
        OneOffDue shown = charges.stream().filter(this::paid).findFirst()
                .orElse(charges.isEmpty() ? null : charges.get(charges.size() - 1));
        Invoice invoice = shown == null ? null : invoice(shown);
        String status = status(si, shown == null ? null
                : OneOffDueRules.statusOf(invoice == null ? null : invoice.getStatus()));
        return OnboardingPaymentDTO.builder()
                .stepInstanceId(si.getId())
                .title(shown != null ? shown.getTitle() : config.title())
                .instructions(config.instructions())
                .amount(invoice != null && invoice.getTotalAmount() != null ? invoice.getTotalAmount()
                        : shown != null ? shown.getAmount() : config.amount())
                .currency(invoice != null && invoice.getCurrency() != null ? invoice.getCurrency()
                        : shown != null ? shown.getCurrency() : null)
                .dueDate(shown == null ? null : shown.getDueDate())
                .status(status)
                .invoiceId(invoice == null ? null : invoice.getId())
                .invoiceNumber(invoice == null ? null : invoice.getInvoiceNumber())
                .paymentLink("DUE".equals(status) ? invoiceService.payLinkFor(invoice) : null)
                .waivedReason(canManage && "WAIVED".equals(status) ? si.getSkipReason() : null)
                .canManage(canManage)
                .build();
    }

    static String status(OnboardingStepInstance si, String chargeStatus) {
        if (OneOffDueRules.STATUS_PAID.equals(chargeStatus)) return "PAID";
        boolean completed = OnboardingStepInstanceStatus.COMPLETED.name().equals(si.getStatus());
        if (chargeStatus == null) return completed ? "WAIVED" : "PREPARING";
        if (OneOffDueRules.STATUS_DUE.equals(chargeStatus)) return "DUE";
        return completed ? "WAIVED" : "CANCELLED";
    }

    private void raise(OnboardingStepInstance si, PaymentStepConfig config, BigDecimal amount, LocalDate dueDate,
                       String actorUserId) {
        OnboardingInstance instance = instance(si);
        oneOffDueService.createForOnboardingStep(instance.getInstituteId(), instance.getEffectiveSubjectUserId(),
                amount, dueDate, config.title(), si.getId(), actorUserId);
    }

    /** Oldest first. */
    private List<OneOffDue> charges(OnboardingStepInstance si) {
        return oneOffDueRepository.findByInstituteIdAndSourceTypeAndSourceId(instance(si).getInstituteId(),
                        OneOffDue.SOURCE_ONBOARDING_STEP, si.getId()).stream()
                .sorted(Comparator.comparing(OneOffDue::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    private boolean paid(OneOffDue due) {
        return OneOffDueRules.STATUS_PAID.equals(chargeStatus(due));
    }

    private boolean due(OneOffDue due) {
        return OneOffDueRules.STATUS_DUE.equals(chargeStatus(due));
    }

    private String chargeStatus(OneOffDue due) {
        Invoice invoice = invoice(due);
        return OneOffDueRules.statusOf(invoice == null ? null : invoice.getStatus());
    }

    private Invoice invoice(OneOffDue due) {
        return due.getInvoiceId() == null ? null : invoiceRepository.findById(due.getInvoiceId()).orElse(null);
    }

    private OnboardingInstance instance(OnboardingStepInstance si) {
        return instanceRepository.findById(si.getOnboardingInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
    }

    private OnboardingStep step(OnboardingStepInstance si) {
        return stepRepository.findById(si.getStepId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
    }
}
