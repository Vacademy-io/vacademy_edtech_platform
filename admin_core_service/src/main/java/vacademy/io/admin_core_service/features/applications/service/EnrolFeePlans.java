package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.applications.dto.EnrolOptionsDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.fee_management.repository.ComplexPaymentOptionRepository;
import vacademy.io.admin_core_service.features.fee_management.service.CpoValidationService;
import vacademy.io.admin_core_service.features.fee_management.service.StudentFeePaymentGenerationService;
import vacademy.io.admin_core_service.features.institute_learner.entity.StudentSessionInstituteGroupMapping;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.enums.UserPlanStatusEnum;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.UserPlanService;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The fee plans a batch is offered on, and putting a new student on one. A plan reaches a batch the way
 * it always has, through an enrolment invite, so admissions bill exactly like every other way of enrolling.
 */
@Component
@RequiredArgsConstructor
public class EnrolFeePlans {

    private final NamedParameterJdbcTemplate jdbc;
    private final EnrollInviteService enrollInvites;
    private final PaymentOptionService paymentOptions;
    private final UserPlanService userPlans;
    private final CpoValidationService cpoValidation;
    private final StudentFeePaymentGenerationService bills;
    private final StudentSessionRepository enrolments;
    private final ComplexPaymentOptionRepository plans;

    private record Offer(String planId, String name, java.math.BigDecimal total, String inviteId) {
    }

    /** Plans in use for this batch, each once: the invite that offered it first is the one billed under. */
    private List<Offer> offers(String batchId) {
        Map<String, Offer> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT cpo.id, cpo.name, b.enroll_invite_id,
                       (SELECT COALESCE(SUM(ai.amount), 0) FROM fee_type ft
                        JOIN assigned_fee_value afv ON afv.fee_type_id = ft.id
                        JOIN aft_installments ai ON ai.assigned_fee_value_id = afv.id
                        WHERE ft.cpo_id = cpo.id) AS total
                FROM package_session_learner_invitation_to_payment_option b
                JOIN payment_option po ON po.id = b.payment_option_id
                JOIN complex_payment_option cpo ON cpo.id = po.complex_payment_option_id
                WHERE b.package_session_id = :batchId AND b.status = 'ACTIVE' AND cpo.status = 'ACTIVE'
                ORDER BY cpo.name, b.created_at
                """, new MapSqlParameterSource("batchId", batchId), rs -> {
            out.putIfAbsent(rs.getString("id"), new Offer(rs.getString("id"), rs.getString("name"),
                    rs.getBigDecimal("total"), rs.getString("enroll_invite_id")));
        });
        return new ArrayList<>(out.values());
    }

    public List<EnrolOptionsDTO.FeePlan> offered(String batchId) {
        return offers(batchId).stream().map(o -> new EnrolOptionsDTO.FeePlan(o.planId(), o.name(), o.total())).toList();
    }

    /**
     * The plan to bill on: the one asked for, or the batch's only one. Null when the batch has none, which
     * enrols without bills as before.
     */
    public String choose(String batchId, String askedFor) {
        List<Offer> offers = offers(batchId);
        if (askedFor != null && !askedFor.isBlank()) {
            if (offers.stream().noneMatch(o -> o.planId().equals(askedFor))) {
                throw new InvalidRequestException("That fee plan is not offered for this batch.");
            }
            return askedFor;
        }
        if (offers.size() > 1) throw new InvalidRequestException("Choose the fee plan they are on.");
        return offers.isEmpty() ? null : offers.get(0).planId();
    }

    /** Their plan and its bills, tied to the enrolment just made. Inside the caller's transaction. */
    public void bill(String instituteId, String userId, String batchId, String planId, String centreId) {
        Offer offer = offers(batchId).stream().filter(o -> o.planId().equals(planId)).findFirst()
                .orElseThrow(() -> new InvalidRequestException("That fee plan is not offered for this batch."));
        cpoValidation.validateCpoForPackageSession(batchId, planId);
        EnrollInvite invite = enrollInvites.findById(offer.inviteId());
        PaymentOption option = paymentOptions.findByComplexPaymentOptionId(planId)
                .orElseGet(() -> paymentOptions.findOrCreateMirrorForCpo(plans.findById(planId)
                        .orElseThrow(() -> new InvalidRequestException("That fee plan no longer exists."))));
        PaymentPlan plan = option.getPaymentPlans() == null || option.getPaymentPlans().isEmpty()
                ? null : option.getPaymentPlans().get(0);
        UserPlan userPlan = userPlans.createUserPlan(userId, plan, null, invite, option, null,
                UserPlanStatusEnum.ACTIVE.name(), null, centreId, new Date());
        for (StudentSessionInstituteGroupMapping enrolment :
                enrolments.findByUserIdAndPackageSession_IdAndStatus(userId, batchId, "ACTIVE")) {
            if (enrolment.getUserPlanId() == null) {
                enrolment.setUserPlanId(userPlan.getId());
                enrolments.save(enrolment);
            }
        }
        bills.generateFeeBills(userPlan.getId(), planId, userId, instituteId);
    }
}
