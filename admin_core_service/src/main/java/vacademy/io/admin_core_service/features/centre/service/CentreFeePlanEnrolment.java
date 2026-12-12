package vacademy.io.admin_core_service.features.centre.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.entity.PackageSessionLearnerInvitationToPaymentOption;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionLearnerInvitationToPaymentOptionRepository;
import vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO;
import vacademy.io.admin_core_service.features.fee_management.service.CpoValidationService;
import vacademy.io.admin_core_service.features.learner.dto.CentreFeePlanOptionsDTO;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgEnrollRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.enums.PaymentOptionType;
import vacademy.io.admin_core_service.features.user_subscription.enums.UserPlanSourceEnum;
import vacademy.io.admin_core_service.features.user_subscription.enums.UserPlanStatusEnum;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Enrolling a learner into a centre on one of the institute's fee plans, instead of the
 * centre's free seat plan.
 *
 * <p>Applies only when the enrolment names a payment option AND the institute has turned
 * {@code CENTRE_SETTING.centreFeePlanEnrolment} on. Otherwise {@link #resolve} answers null and
 * the caller's flow is exactly what it was.
 *
 * <p>When it applies: the option must be one the institute offers for that batch (through an
 * active enrol invite that is the head office's or the centre's own); the learner gets a plan
 * of their own on that invite and option, filed under the centre. Bills generated for that
 * plan, payments on it and their receipts then carry the centre like any other enrolment's.
 */
@Slf4j
@Component
public class CentreFeePlanEnrolment {

    /** The fee plan chosen for an enrolment: the option, and the invite that offers it for the batch. */
    public record Choice(PaymentOption option, EnrollInvite invite, String packageSessionId) {
        public boolean isFeeSchedule() {
            return PaymentOptionType.CPO.name().equalsIgnoreCase(option.getType());
        }
    }

    private final CentreSettings centreSettings;
    private final CollectionRights collectionRights;
    private final PaymentOptionRepository paymentOptionRepository;
    private final PackageSessionLearnerInvitationToPaymentOptionRepository offeredOptionRepository;
    private final CpoValidationService cpoValidationService;
    private final UserPlanRepository userPlanRepository;

    public CentreFeePlanEnrolment(CentreSettings centreSettings, CollectionRights collectionRights,
            PaymentOptionRepository paymentOptionRepository,
            PackageSessionLearnerInvitationToPaymentOptionRepository offeredOptionRepository,
            CpoValidationService cpoValidationService, UserPlanRepository userPlanRepository) {
        this.centreSettings = centreSettings;
        this.collectionRights = collectionRights;
        this.paymentOptionRepository = paymentOptionRepository;
        this.offeredOptionRepository = offeredOptionRepository;
        this.cpoValidationService = cpoValidationService;
        this.userPlanRepository = userPlanRepository;
    }

    /**
     * The fee plan this enrolment is made on, or null when the enrolment keeps its usual flow
     * (no option named, the setting off, or the option named is a free one). Refuses, before
     * anything is created, an option the institute does not offer for the batch.
     */
    public Choice resolve(SubOrgEnrollRequestDTO request, List<String> packageSessionIds, String callerUserId) {
        if (request == null || !StringUtils.hasText(request.getPaymentOptionId())) {
            return null;
        }
        CentreSettings.Values settings = centreSettings.of(request.getInstituteId());
        if (!settings.centreFeePlanEnrolment()) {
            return null;
        }
        // The option id may be the option's own or the fee schedule's it mirrors.
        PaymentOption option = paymentOptionRepository.findById(request.getPaymentOptionId())
                .orElseGet(() -> paymentOptionRepository
                        .findByComplexPaymentOptionId(request.getPaymentOptionId()).orElse(null));
        if (option == null) {
            throw new VacademyException("The selected fee plan was not found.");
        }
        if (PaymentOptionType.FREE.name().equalsIgnoreCase(option.getType())) {
            return null;
        }
        if (packageSessionIds == null || packageSessionIds.size() != 1) {
            throw new VacademyException("A fee plan can be attached when enrolling into one batch at a time.");
        }
        String packageSessionId = packageSessionIds.get(0);
        EnrollInvite invite = offeringInvite(option, packageSessionId, request.getInstituteId(), request.getSubOrgId());
        if (invite == null) {
            throw new VacademyException("This fee plan is not offered for the selected batch.");
        }
        Choice choice = new Choice(option, invite, packageSessionId);
        if (choice.isFeeSchedule()) {
            if (!StringUtils.hasText(option.getComplexPaymentOptionId())) {
                throw new VacademyException("This fee plan is not set up correctly.");
            }
            cpoValidationService.validateCpoForPackageSession(packageSessionId, option.getComplexPaymentOptionId());
        }
        // A percent discount is known before any bill exists: refuse it now, before an account
        // is created. Every other form of discount is checked once the bills are written.
        DiscountSpecDTO discount = request.getCpoConfig() != null ? request.getCpoConfig().getCpoDiscount() : null;
        if (discount != null && discount.getValue() != null
                && DiscountSpecDTO.TYPE_PERCENTAGE.equalsIgnoreCase(discount.getType())) {
            collectionRights.requireEnrolmentDiscountWithinLimit(callerUserId, request.getInstituteId(),
                    BigDecimal.valueOf(discount.getValue()));
        }
        return choice;
    }

    /** The active invite of the institute offering this option for the batch: the centre's own first, else the head office's. */
    private EnrollInvite offeringInvite(PaymentOption option, String packageSessionId, String instituteId,
            String subOrgId) {
        Offer offer = offersForBatch(packageSessionId, instituteId, subOrgId).get(option.getId());
        return offer == null ? null : offer.invite();
    }

    /** One option offered for a batch, with the invite that offers it to this centre. */
    private record Offer(PaymentOption option, EnrollInvite invite) {
    }

    /**
     * Every option offered for the batch to this centre, by option id: through an active invite
     * of the institute that is the head office's or the centre's own. Where both offer the same
     * option the centre's own invite is the one kept. The one rule behind both what may be
     * chosen ({@link #resolve}) and what is listed ({@link #options}).
     */
    private Map<String, Offer> offersForBatch(String packageSessionId, String instituteId, String subOrgId) {
        Map<String, Offer> offers = new LinkedHashMap<>();
        Set<String> fromCentre = new HashSet<>();
        for (PackageSessionLearnerInvitationToPaymentOption offered : offeredOptionRepository
                .findActiveByPackageSessionIdsAndInstituteId(List.of(packageSessionId), instituteId)) {
            if (offered.getPaymentOption() == null || offered.getPaymentOption().getId() == null
                    || offered.getEnrollInvite() == null) {
                continue;
            }
            PaymentOption option = offered.getPaymentOption();
            EnrollInvite invite = offered.getEnrollInvite();
            if (StringUtils.hasText(invite.getSubOrgId())) {
                if (invite.getSubOrgId().equals(subOrgId) && fromCentre.add(option.getId())) {
                    offers.put(option.getId(), new Offer(option, invite));
                }
            } else {
                offers.putIfAbsent(option.getId(), new Offer(option, invite));
            }
        }
        return offers;
    }

    /**
     * The fee plans this centre may choose when adding a learner to the batch: exactly the
     * options {@link #resolve} accepts for it. Free options are left out (choosing none is the
     * usual flow), and so is a fee schedule that could not be used for the batch. With the
     * setting off nothing is looked up.
     */
    @Transactional(readOnly = true)
    public CentreFeePlanOptionsDTO options(String instituteId, String subOrgId, String packageSessionId) {
        if (!centreSettings.of(instituteId).centreFeePlanEnrolment()) {
            return CentreFeePlanOptionsDTO.builder().enabled(false).options(List.of()).build();
        }
        List<CentreFeePlanOptionsDTO.Option> listed = new ArrayList<>();
        if (StringUtils.hasText(packageSessionId) && StringUtils.hasText(subOrgId)) {
            for (Offer offer : offersForBatch(packageSessionId, instituteId, subOrgId).values()) {
                PaymentOption option = offer.option();
                if (PaymentOptionType.FREE.name().equalsIgnoreCase(option.getType())) {
                    continue;
                }
                Choice choice = new Choice(option, offer.invite(), packageSessionId);
                if (choice.isFeeSchedule() && !feeScheduleUsable(option, packageSessionId)) {
                    continue;
                }
                listed.add(describe(choice));
            }
        }
        return CentreFeePlanOptionsDTO.builder().enabled(true).options(listed).build();
    }

    /** Whether {@link #resolve} would take this fee schedule for the batch. */
    private boolean feeScheduleUsable(PaymentOption option, String packageSessionId) {
        if (!StringUtils.hasText(option.getComplexPaymentOptionId())) {
            return false;
        }
        try {
            cpoValidationService.validateCpoForPackageSession(packageSessionId, option.getComplexPaymentOptionId());
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }

    private CentreFeePlanOptionsDTO.Option describe(Choice choice) {
        PaymentOption option = choice.option();
        EnrollInvite invite = choice.invite();
        Double amount = null;
        String currency = invite.getCurrency();
        // One price is clear only for a plain option with a single plan; a fee schedule's
        // bills carry their own amounts.
        List<PaymentPlan> plans = option.getPaymentPlans();
        if (!choice.isFeeSchedule() && plans != null && plans.size() == 1) {
            amount = plans.get(0).getActualPrice();
            if (StringUtils.hasText(plans.get(0).getCurrency())) {
                currency = plans.get(0).getCurrency();
            }
        }
        return CentreFeePlanOptionsDTO.Option.builder()
                .paymentOptionId(option.getId())
                .name(option.getName())
                .type(option.getType())
                .isFeeSchedule(choice.isFeeSchedule())
                .complexPaymentOptionId(choice.isFeeSchedule() ? option.getComplexPaymentOptionId() : null)
                .amount(amount)
                .currency(currency)
                .enrollInviteId(invite.getId())
                .offeredBy(StringUtils.hasText(invite.getSubOrgId()) ? "CENTRE" : "INSTITUTE")
                .build();
    }

    /**
     * The learner's own plan on the chosen fee plan, filed under the centre. A fee schedule
     * starts awaiting payment, as it does when it is attached to an existing enrolment.
     */
    public String createPlan(String learnerUserId, String subOrgId, Choice choice) {
        UserPlan plan = new UserPlan();
        plan.setUserId(learnerUserId);
        plan.setSource(UserPlanSourceEnum.SUB_ORG.name());
        plan.setSubOrgId(subOrgId);
        plan.setStatus(choice.isFeeSchedule()
                ? UserPlanStatusEnum.PENDING_FOR_PAYMENT.name() : UserPlanStatusEnum.ACTIVE.name());
        plan.setStartDate(new Date());
        plan.setEnrollInviteId(choice.invite().getId());
        plan.setPaymentOptionId(choice.option().getId());
        List<PaymentPlan> plans = choice.option().getPaymentPlans();
        if (plans != null && !plans.isEmpty()) {
            PaymentPlan first = plans.get(0);
            plan.setPaymentPlanId(first.getId());
            if (first.getValidityInDays() != null) {
                Calendar end = Calendar.getInstance();
                end.add(Calendar.DAY_OF_YEAR, first.getValidityInDays());
                plan.setEndDate(end.getTime());
            }
        }
        plan = userPlanRepository.save(plan);
        log.info("Created fee-plan UserPlan id={} for learner={} in centre={} option={}",
                plan.getId(), learnerUserId, subOrgId, choice.option().getId());
        return plan.getId();
    }

    /**
     * After the bills are written and the enrolment's terms applied: what was taken off the
     * plan's fee must be within what centre staff may give. Not checked for other callers.
     */
    public void requireDiscountWithinLimit(String callerUserId, String instituteId, String userPlanId) {
        collectionRights.requireEnrolmentDiscountWithinLimit(callerUserId, instituteId,
                collectionRights.planDiscountGivenPercent(userPlanId));
    }
}
