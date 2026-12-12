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

    private record Offer(String planId, String name, String inviteId, java.math.BigDecimal total,
                         List<EnrolOptionsDTO.Option> options) {
    }

    /**
     * Plans in use for this batch, each once: the invite that offered it first is the one billed under.
     * A plan's total is what everybody pays; its optional parts are listed beside it.
     */
    private List<Offer> offers(String batchId) {
        Map<String, String[]> plans = new LinkedHashMap<>();
        jdbc.query("""
                SELECT cpo.id, cpo.name, b.enroll_invite_id
                FROM package_session_learner_invitation_to_payment_option b
                JOIN payment_option po ON po.id = b.payment_option_id
                JOIN complex_payment_option cpo ON cpo.id = po.complex_payment_option_id
                WHERE b.package_session_id = :batchId AND b.status = 'ACTIVE' AND cpo.status = 'ACTIVE'
                ORDER BY cpo.name, b.created_at
                """, new MapSqlParameterSource("batchId", batchId), rs -> {
            plans.putIfAbsent(rs.getString("id"), new String[]{rs.getString("name"), rs.getString("enroll_invite_id")});
        });
        if (plans.isEmpty()) return List.of();
        Map<String, java.math.BigDecimal> totals = new java.util.HashMap<>();
        Map<String, List<EnrolOptionsDTO.Option>> options = new java.util.HashMap<>();
        // A part with instalments is worth their sum; one without is worth its own amount.
        jdbc.query("""
                SELECT ft.cpo_id, ft.id, ft.name, COALESCE(ft.is_skippable, FALSE) AS optional,
                       COALESCE(SUM(COALESCE(
                           (SELECT SUM(ai.amount) FROM aft_installments ai
                            WHERE ai.assigned_fee_value_id = afv.id AND COALESCE(ai.status, '') <> 'DELETED'),
                           afv.amount, 0)), 0) AS total
                FROM fee_type ft
                LEFT JOIN assigned_fee_value afv ON afv.fee_type_id = ft.id AND COALESCE(afv.status, '') <> 'DELETED'
                WHERE ft.cpo_id IN (:ids) AND COALESCE(ft.status, '') <> 'DELETED'
                GROUP BY ft.cpo_id, ft.id, ft.name, ft.is_skippable
                ORDER BY ft.name
                """, new MapSqlParameterSource("ids", plans.keySet()), rs -> {
            String planId = rs.getString("cpo_id");
            if (rs.getBoolean("optional")) {
                options.computeIfAbsent(planId, k -> new ArrayList<>())
                        .add(new EnrolOptionsDTO.Option(rs.getString("id"), rs.getString("name"), rs.getBigDecimal("total")));
            } else {
                totals.merge(planId, rs.getBigDecimal("total"), java.math.BigDecimal::add);
            }
        });
        List<Offer> out = new ArrayList<>();
        plans.forEach((id, plan) -> out.add(new Offer(id, plan[0], plan[1],
                totals.getOrDefault(id, java.math.BigDecimal.ZERO), options.getOrDefault(id, List.of()))));
        return out;
    }

    public List<EnrolOptionsDTO.FeePlan> offered(String batchId) {
        return offers(batchId).stream()
                .map(o -> new EnrolOptionsDTO.FeePlan(o.planId(), o.name(), o.total(), o.options())).toList();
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

    /** Their plan and its bills, with the optional parts they take, tied to the enrolment just made. Inside the caller's transaction. */
    public void bill(String instituteId, String userId, String batchId, String planId, String centreId,
                     List<String> optionIds) {
        Offer offer = offers(batchId).stream().filter(o -> o.planId().equals(planId)).findFirst()
                .orElseThrow(() -> new InvalidRequestException("That fee plan is not offered for this batch."));
        List<String> taken = optionIds == null ? List.of() : optionIds;
        if (!offer.options().stream().map(EnrolOptionsDTO.Option::id).toList().containsAll(taken)) {
            throw new InvalidRequestException("One of the optional fees is not part of this fee plan.");
        }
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
        bills.generateFeeBills(userPlan.getId(), planId, userId, instituteId, taken);
    }
}
