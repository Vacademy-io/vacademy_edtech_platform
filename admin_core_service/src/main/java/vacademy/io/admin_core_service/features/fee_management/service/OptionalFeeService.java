package vacademy.io.admin_core_service.features.fee_management.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.admission_package.repository.AdmissionPackageCourseRepository;
import vacademy.io.admin_core_service.features.centre.service.CentreStampService;
import vacademy.io.admin_core_service.features.fee_management.dto.OptionalFeeDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.StopDuesRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.entity.AftInstallment;
import vacademy.io.admin_core_service.features.fee_management.entity.AssignedFeeValue;
import vacademy.io.admin_core_service.features.fee_management.entity.ComplexPaymentOption;
import vacademy.io.admin_core_service.features.fee_management.entity.FeeType;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.fee_management.repository.AftInstallmentRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.AssignedFeeValueRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.ComplexPaymentOptionRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.FeeTypeRepository;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeePaymentRepository;
import vacademy.io.admin_core_service.features.user_account.service.UserAccountLedgerService;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Optional parts of a fee plan for a student who is already enrolled: starting one part-way through
 * the year (bills only what falls due from then on) and stopping one (what is still unpaid stops
 * being owed, the same way Stop dues does).
 */
@Service
@RequiredArgsConstructor
public class OptionalFeeService {

    private static final String DELETED = "DELETED";
    private static final String CANCELLED = FeeBillCancellationService.CANCELLED;

    private final UserPlanRepository userPlans;
    private final ComplexPaymentOptionRepository plans;
    private final FeeTypeRepository feeTypes;
    private final AssignedFeeValueRepository feeValues;
    private final AftInstallmentRepository templates;
    private final StudentFeePaymentRepository bills;
    private final UserAccountLedgerService ledger;
    private final CentreStampService centreStamp;
    private final FeeStopDuesService stopDues;
    private final AdmissionPackageCourseRepository packageCourses;

    /** The student's plan and the fee plan it is on. */
    public record Subject(UserPlan userPlan, ComplexPaymentOption plan) {
    }

    public Subject subject(String userPlanId) {
        UserPlan userPlan = userPlans.findById(userPlanId)
                .orElseThrow(() -> new VacademyException("This student's fee plan was not found."));
        String planId = userPlan.getPaymentOption() == null ? null : userPlan.getPaymentOption().getComplexPaymentOptionId();
        ComplexPaymentOption plan = !StringUtils.hasText(planId) ? null : plans.findById(planId).orElse(null);
        if (plan == null) throw new VacademyException("This student is not on a fee plan.");
        return new Subject(userPlan, plan);
    }

    @Transactional(readOnly = true)
    public List<OptionalFeeDTO> list(Subject subject) {
        List<StudentFeePayment> theirs = bills.findByUserPlanId(subject.userPlan().getId());
        List<OptionalFeeDTO> out = new ArrayList<>();
        for (FeeType part : optionalParts(subject.plan().getId())) {
            List<AssignedFeeValue> values = valuesOf(part);
            List<OptionalFeeDTO.Installment> schedule = new ArrayList<>();
            BigDecimal total = BigDecimal.ZERO;
            for (AssignedFeeValue value : values) {
                List<AftInstallment> template = templateOf(value);
                if (template.isEmpty()) {
                    total = total.add(nz(value.getAmount()));
                } else {
                    for (AftInstallment i : template) {
                        schedule.add(new OptionalFeeDTO.Installment(i.getDueDate(), nz(i.getAmount())));
                        total = total.add(nz(i.getAmount()));
                    }
                }
            }
            List<StudentFeePayment> live = billsOf(theirs, values);
            BigDecimal owed = live.stream().filter(FeeBillCancellationService::isOpen)
                    .map(b -> nz(b.getAmountExpected()).subtract(nz(b.getAmountPaid())).max(BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            out.add(new OptionalFeeDTO(part.getId(), part.getName(), total, !live.isEmpty(), owed, schedule));
        }
        return out;
    }

    /** Bills what falls due on or after fromDate. A part with no schedule is one bill, due that day. */
    @Transactional
    public int add(Subject subject, String feeTypeId, LocalDate fromDate) {
        UserPlan userPlan = subject.userPlan();
        if ("TERMINATED".equalsIgnoreCase(userPlan.getStatus()) || "CANCELED".equalsIgnoreCase(userPlan.getStatus())) {
            throw new VacademyException("This student has left the course, so nothing can be added to its fees.");
        }
        refusePackageCourse(userPlan.getId());
        FeeType part = optionalPart(subject, feeTypeId);
        List<AssignedFeeValue> values = valuesOf(part);
        if (!billsOf(bills.findByUserPlanId(userPlan.getId()), values).isEmpty()) {
            throw new VacademyException("They already take " + part.getName() + ".");
        }
        LocalDate from = fromDate == null ? LocalDate.now() : fromDate;
        String instituteId = subject.plan().getInstituteId();
        String centreId = centreStamp.centreForNewBills(userPlan.getId());
        int made = 0;
        for (AssignedFeeValue value : values) {
            List<AftInstallment> template = templateOf(value);
            if (template.isEmpty()) {
                save(userPlan, subject.plan().getId(), part, value, null, null, nz(value.getAmount()), from, null, instituteId, centreId);
                made++;
                continue;
            }
            for (AftInstallment i : template) {
                if (i.getDueDate() != null && i.getDueDate().isBefore(from)) continue;
                save(userPlan, subject.plan().getId(), part, value, i.getId(), i.getInstallmentNumber(), nz(i.getAmount()),
                        i.getDueDate() == null ? from : i.getDueDate(), i.getStartDate(), instituteId, centreId);
                made++;
            }
        }
        if (made == 0) {
            throw new VacademyException("Every instalment of " + part.getName()
                    + " falls due before that date, so there is nothing left to bill. Choose an earlier date.");
        }
        return made;
    }

    /** What is still unpaid from fromDate on stops being owed; what was paid stays paid. */
    @Transactional
    public int stop(Subject subject, String feeTypeId, LocalDate fromDate, String reason, String adminUserId) {
        refusePackageCourse(subject.userPlan().getId());
        FeeType part = optionalPart(subject, feeTypeId);
        List<StudentFeePayment> theirs = billsOf(bills.findByUserPlanId(subject.userPlan().getId()), valuesOf(part));
        List<StudentFeePayment> open = FeeStopDuesService.onAndAfter(theirs, fromDate).stream()
                .filter(FeeBillCancellationService::isOpen).toList();
        if (open.isEmpty()) throw new VacademyException("Nothing is owed on " + part.getName() + " from that date.");
        StopDuesRequestDTO request = StopDuesRequestDTO.builder()
                .reason(StringUtils.hasText(reason) ? reason : "Stopped " + part.getName()).build();
        return stopDues.stop(open, request, subject.userPlan().getUserId(), subject.plan().getInstituteId(),
                List.of(subject.userPlan().getId()), adminUserId).getStopped();
    }

    private void save(UserPlan userPlan, String planId, FeeType part, AssignedFeeValue value, String installmentId,
                      Integer number, BigDecimal amount, LocalDate due, LocalDate start, String instituteId, String centreId) {
        StudentFeePayment bill = new StudentFeePayment();
        bill.setUserId(userPlan.getUserId());
        bill.setUserPlanId(userPlan.getId());
        bill.setCpoId(planId);
        bill.setAsvId(value.getId());
        bill.setIId(installmentId);
        bill.setInstallmentNumber(number);
        bill.setFeeTypeId(part.getId());
        bill.setIsSkippable(true);
        bill.setAmountExpected(amount);
        bill.setAmountPaid(BigDecimal.ZERO);
        bill.setDueDate(Date.valueOf(due));
        if (start != null) bill.setStartDate(Date.valueOf(start));
        bill.setStatus("PENDING");
        bill.setInstituteId(instituteId);
        bill.setSubOrgId(centreId);
        StudentFeePayment saved = bills.save(bill);
        ledger.recordDebitAccrual(userPlan.getUserId(), instituteId, amount, "INR", due,
                "STUDENT_FEE_PAYMENT", saved.getId(), null, part.getName() + " added");
    }

    private List<FeeType> optionalParts(String planId) {
        return feeTypes.findByCpoId(planId).stream()
                .filter(t -> Boolean.TRUE.equals(t.getIsSkippable()) && !DELETED.equalsIgnoreCase(t.getStatus())).toList();
    }

    private FeeType optionalPart(Subject subject, String feeTypeId) {
        return optionalParts(subject.plan().getId()).stream().filter(t -> t.getId().equals(feeTypeId)).findFirst()
                .orElseThrow(() -> new VacademyException("That is not an optional fee of this student's fee plan."));
    }

    private List<AssignedFeeValue> valuesOf(FeeType part) {
        return feeValues.findByFeeTypeIdAndStatusNot(part.getId(), DELETED);
    }

    private List<AftInstallment> templateOf(AssignedFeeValue value) {
        return templates.findByAssignedFeeValueIdOrderByInstallmentNumberAsc(value.getId()).stream()
                .filter(i -> !DELETED.equalsIgnoreCase(i.getStatus())).toList();
    }

    /** Their bills for this part that still stand: a stopped (cancelled) bill no longer counts as taking it. */
    private static List<StudentFeePayment> billsOf(List<StudentFeePayment> theirs, List<AssignedFeeValue> values) {
        Set<String> ids = values.stream().map(AssignedFeeValue::getId).collect(Collectors.toSet());
        return theirs.stream().filter(b -> ids.contains(b.getAsvId()) && !CANCELLED.equalsIgnoreCase(b.getStatus())).toList();
    }

    private void refusePackageCourse(String userPlanId) {
        if (packageCourses.findByUserPlanId(userPlanId).isPresent()) {
            throw new VacademyException("This course is part of an admission package, so its fees are changed on the package.");
        }
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
