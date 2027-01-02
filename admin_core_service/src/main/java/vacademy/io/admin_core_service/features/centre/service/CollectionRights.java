package vacademy.io.admin_core_service.features.centre.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who may record a payment or give a discount on a learner's fee plan. One rule, read by every
 * route that does either.
 *
 * <p>The rule, for a caller, an action and the record it acts on:
 * <ol>
 *   <li>A caller with no ACTIVE centre assignment (a faculty mapping linked to a
 *       sub-organisation) is not centre staff and is always allowed here; the route's own access
 *       checks decide the rest.</li>
 *   <li>A caller who holds ADMIN in the record's institute is always allowed, even with a
 *       centre assignment.</li>
 *   <li>Centre staff are refused unless the record's institute has turned
 *       {@code CENTRE_SETTING.centreCollection} on. This is the default and is what applied
 *       before the setting existed.</li>
 *   <li>With it on, two actions open up: recording an offline payment, and setting the
 *       plan-level discount. Every other change to a fee plan stays with the institute.</li>
 *   <li>The record must belong to one of the caller's own centres in that institute
 *       ({@link CentreScopeGuard#recordWithin}).</li>
 *   <li>A discount must not exceed {@code centreMaxDiscountPercent} of the plan's fee. Removing
 *       a discount is always within the limit. A larger concession goes through the existing
 *       adjustment request, which an approver reviews.</li>
 * </ol>
 */
@Slf4j
@Component
public class CollectionRights {

    private static final List<String> ACTIVE = List.of("ACTIVE");
    private static final String CENTRE_COLLECTION = "centre_collection";

    /** What a caller is doing. The label completes "Only the parent institute admin can ...". */
    public enum Action {
        RECORD_PAYMENT("record offline payment", true),
        PLAN_DISCOUNT("apply CPO discount", true),
        MODIFY_INSTALLMENT("modify installment", false),
        SPLIT_INSTALLMENT("split an installment", false);

        private final String label;
        private final boolean opensWithCentreCollection;

        Action(String label, boolean opensWithCentreCollection) {
            this.label = label;
            this.opensWithCentreCollection = opensWithCentreCollection;
        }
    }

    public enum Outcome {
        /** Not centre staff, or centre staff acting within what the institute allows. */
        ALLOWED,
        /** Centre staff where the institute keeps this action to itself (the default). */
        INSTITUTE_ONLY,
        /** Centre staff acting on a record of another centre or of head office. */
        OTHER_CENTRE,
        /** Centre staff asking for a discount above the institute's limit. */
        ABOVE_DISCOUNT_LIMIT
    }

    public record Decision(Outcome outcome, String reason, BigDecimal limitPercent) {
        public boolean allowed() {
            return outcome == Outcome.ALLOWED;
        }

        static Decision allow(String reason) {
            return new Decision(Outcome.ALLOWED, reason, null);
        }
    }

    /** The record an action is about. Any part may be null; what is given is what is checked. */
    public record Target(String instituteId, String userPlanId, Collection<String> billIds, String learnerUserId,
                         String invoiceId, String centreId) {
        public static Target plan(String userPlanId) {
            return new Target(null, userPlanId, null, null, null, null);
        }

        public static Target bills(Collection<String> billIds) {
            return new Target(null, null, billIds, null, null, null);
        }

        public static Target learner(String instituteId, String learnerUserId) {
            return new Target(instituteId, null, null, learnerUserId, null, null);
        }

        public static Target invoice(String invoiceId) {
            return new Target(null, null, null, null, invoiceId, null);
        }

        /** True when there is something to judge the centre by. */
        boolean names() {
            return StringUtils.hasText(userPlanId) || (billIds != null && !billIds.isEmpty())
                    || StringUtils.hasText(learnerUserId) || StringUtils.hasText(invoiceId)
                    || StringUtils.hasText(centreId);
        }

        /** An enrolment being made into a centre: there is no record yet, only the centre. */
        public static Target centre(String instituteId, String centreId) {
            return new Target(instituteId, null, null, null, null, centreId);
        }
    }

    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final CentreSettings centreSettings;
    private final CentreScopeGuard centreScopeGuard;

    @PersistenceContext
    private EntityManager entityManager;

    public CollectionRights(FacultySubjectPackageSessionMappingRepository facultyMappingRepository,
            CentreSettings centreSettings, CentreScopeGuard centreScopeGuard) {
        this.facultyMappingRepository = facultyMappingRepository;
        this.centreSettings = centreSettings;
        this.centreScopeGuard = centreScopeGuard;
    }

    // ------------------------------------------------------------------ the rule

    /**
     * Decides without refusing or logging. {@code discountPercent} is only asked for
     * {@link Action#PLAN_DISCOUNT}, and only once the caller is known to be centre staff of
     * the record's centre; null (or a null answer) means the discount is being removed.
     */
    public Decision decide(String callerUserId, Action action, Target target, Supplier<BigDecimal> discountPercent) {
        if (!StringUtils.hasText(callerUserId)) {
            return Decision.allow("no_caller"); // an internal call, as before
        }
        List<String> links;
        try {
            links = facultyMappingRepository.findDistinctSubOrgIdsByUserAndLinkage(callerUserId, ACTIVE);
        } catch (Exception e) {
            // As before: a failed lookup must not stop the institute's own staff.
            log.warn("Could not verify centre assignments for userId={} ({}); allowing the write.",
                    callerUserId, e.getMessage());
            return Decision.allow("lookup_failed");
        }
        if (links == null || links.isEmpty()) {
            return Decision.allow("not_centre_staff");
        }
        String instituteId = instituteOf(target);
        if (centreScopeGuard.callerIsInstituteAdmin(callerUserId, instituteId)) {
            // An institute admin who also holds a centre assignment is never narrowed.
            return Decision.allow("institute_admin");
        }
        if (!action.opensWithCentreCollection) {
            return new Decision(Outcome.INSTITUTE_ONLY, "institute_only_action", null);
        }
        CentreSettings.Values settings = centreSettings.of(instituteId);
        if (!StringUtils.hasText(instituteId) || !settings.centreCollection()) {
            return new Decision(Outcome.INSTITUTE_ONLY, "centre_collection_off", null);
        }
        Set<String> centres = centresOf(links, instituteId);
        if (!within(centres, target)) {
            return new Decision(Outcome.OTHER_CENTRE, target.names() ? "other_centre" : "no_record_to_judge", null);
        }
        if (action == Action.PLAN_DISCOUNT && discountPercent != null) {
            BigDecimal percent = discountPercent.get();
            if (percent != null && percent.compareTo(settings.centreMaxDiscountPercent()) > 0) {
                return new Decision(Outcome.ABOVE_DISCOUNT_LIMIT, "discount_above_limit",
                        settings.centreMaxDiscountPercent());
            }
        }
        return Decision.allow(CENTRE_COLLECTION);
    }

    /**
     * True only for centre staff acting within what the institute allows its centres: the
     * caller holds a centre assignment, the institute has opened the action to centres, and the
     * target is of one of the caller's own centres. False for everyone else, an institute admin
     * and staff with no centre assignment included: their access is decided elsewhere.
     */
    public boolean centreStaffMay(String callerUserId, Action action, Target target) {
        Decision decision = decide(callerUserId, action, target, null);
        return decision.allowed() && CENTRE_COLLECTION.equals(decision.reason());
    }

    /** {@link #decide}, refusing when the answer is not {@link Outcome#ALLOWED}. */
    public void require(String callerUserId, Action action, Target target, Supplier<BigDecimal> discountPercent) {
        Decision decision = decide(callerUserId, action, target, discountPercent);
        switch (decision.outcome()) {
            case ALLOWED -> {
            }
            case INSTITUTE_ONLY -> {
                log.warn("Blocked CPO ledger mutation '{}' by sub-org admin userId={} ({})",
                        action.label, callerUserId, decision.reason());
                throw new VacademyException("Only the parent institute admin can " + action.label
                        + " on a CPO ledger.");
            }
            case OTHER_CENTRE -> throw new ForbiddenException(CentreScopeGuard.REFUSED);
            case ABOVE_DISCOUNT_LIMIT -> throw new VacademyException(
                    "This discount is above the limit of " + decision.limitPercent().stripTrailingZeros().toPlainString()
                            + "% a centre can give. Ask the institute admin, or raise a concession request.");
        }
    }

    /**
     * For a route that does not apply this rule yet: evaluates it and, when it would refuse,
     * writes one {@code INSTITUTE_GUARD_WOULD_REFUSE route=collection.<route>} line. Never
     * refuses and never throws.
     */
    public void watch(String route, CustomUserDetails user, Action action, Target target,
            Supplier<BigDecimal> discountPercent) {
        try {
            if (user == null) {
                return;
            }
            Decision decision = decide(user.getUserId(), action, target, discountPercent);
            if (!decision.allowed()) {
                InstituteAccessValidator.logWouldDiffer("collection." + route, user, decision.reason(), "allow");
            }
        } catch (RuntimeException e) {
            log.debug("collection rule watch failed on {}: {}", route, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ discounts

    /**
     * A plan discount as a percent of the plan's fee before any discount: the percent itself,
     * or a flat amount (or the sum of custom shares, whichever is larger) over that fee. Null
     * when there is no discount to apply. 100 when the fee is zero and something is asked for,
     * so it can never slip under a limit.
     */
    public BigDecimal planDiscountPercent(String userPlanId, DiscountSpecDTO spec, Map<String, BigDecimal> customShares) {
        BigDecimal shares = BigDecimal.ZERO;
        if (customShares != null) {
            for (BigDecimal share : customShares.values()) {
                if (share != null && share.signum() > 0) {
                    shares = shares.add(share);
                }
            }
        }
        boolean hasSpec = spec != null && spec.getValue() != null;
        if (!hasSpec && shares.signum() == 0) {
            return null;
        }
        BigDecimal percent = BigDecimal.ZERO;
        BigDecimal flat = shares;
        if (hasSpec) {
            BigDecimal value = BigDecimal.valueOf(spec.getValue());
            if (DiscountSpecDTO.TYPE_PERCENTAGE.equalsIgnoreCase(spec.getType())) {
                percent = value;
            } else {
                flat = flat.max(value);
            }
        }
        if (flat.signum() > 0) {
            BigDecimal gross = planGross(userPlanId);
            BigDecimal flatPercent = gross.signum() > 0
                    ? flat.multiply(BigDecimal.valueOf(100)).divide(gross, 4, RoundingMode.UP)
                    : BigDecimal.valueOf(100);
            percent = percent.max(flatPercent);
        }
        return percent;
    }

    /** True when the caller holds an ACTIVE centre assignment; false when that cannot be read. */
    public boolean isCentreStaff(String callerUserId) {
        if (!StringUtils.hasText(callerUserId)) {
            return false;
        }
        try {
            List<String> links = facultyMappingRepository.findDistinctSubOrgIdsByUserAndLinkage(callerUserId, ACTIVE);
            return links != null && !links.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * For an enrolment made by centre staff: a discount of {@code percent} of the plan's fee
     * must be within the institute's limit. Callers who are not centre staff are not limited.
     */
    public void requireEnrolmentDiscountWithinLimit(String callerUserId, String instituteId, BigDecimal percent) {
        if (percent == null || percent.signum() <= 0 || !isCentreStaff(callerUserId)
                || centreScopeGuard.callerIsInstituteAdmin(callerUserId, instituteId)) {
            return;
        }
        BigDecimal limit = centreSettings.of(instituteId).centreMaxDiscountPercent();
        if (percent.compareTo(limit) > 0) {
            throw new VacademyException("This discount is above the limit of "
                    + limit.stripTrailingZeros().toPlainString()
                    + "% a centre can give. Ask the institute admin, or raise a concession request.");
        }
    }

    /** What has been taken off a plan's fee so far, as a percent of the fee before any discount. */
    public BigDecimal planDiscountGivenPercent(String userPlanId) {
        Object[] row = (Object[]) entityManager.createNativeQuery(
                        "SELECT COALESCE(SUM(COALESCE(b.original_amount, b.amount_expected, 0)), 0),"
                                + " COALESCE(SUM(COALESCE(b.amount_expected, 0)), 0)"
                                + " FROM student_fee_payment b WHERE b.user_plan_id = :planId")
                .setParameter("planId", userPlanId)
                .getSingleResult();
        BigDecimal gross = new BigDecimal(row[0].toString());
        BigDecimal net = new BigDecimal(row[1].toString());
        if (gross.signum() <= 0 || net.compareTo(gross) >= 0) {
            return BigDecimal.ZERO;
        }
        return gross.subtract(net).multiply(BigDecimal.valueOf(100)).divide(gross, 4, RoundingMode.UP);
    }

    private BigDecimal planGross(String userPlanId) {
        Object sum = entityManager.createNativeQuery(
                        "SELECT COALESCE(SUM(COALESCE(b.original_amount, b.amount_expected, 0)), 0)"
                                + " FROM student_fee_payment b WHERE b.user_plan_id = :planId")
                .setParameter("planId", userPlanId)
                .getSingleResult();
        return sum instanceof BigDecimal d ? d : sum instanceof Number n ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.ZERO;
    }

    // ------------------------------------------------------------------ the record

    /** The institute the record belongs to, from the record itself; the given id only when there is no record. */
    String instituteOf(Target target) {
        if (target == null) {
            return null;
        }
        try {
            if (StringUtils.hasText(target.userPlanId())) {
                List<?> rows = entityManager.createNativeQuery(
                                "SELECT COALESCE("
                                        + " (SELECT b.institute_id FROM student_fee_payment b"
                                        + "   WHERE b.user_plan_id = :planId AND b.institute_id IS NOT NULL LIMIT 1),"
                                        + " (SELECT ei.institute_id FROM user_plan up"
                                        + "   JOIN enroll_invite ei ON ei.id = up.enroll_invite_id WHERE up.id = :planId))")
                        .setParameter("planId", target.userPlanId())
                        .getResultList();
                return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
            }
            if (target.billIds() != null && !target.billIds().isEmpty()) {
                List<?> rows = entityManager.createNativeQuery(
                                "SELECT DISTINCT b.institute_id FROM student_fee_payment b WHERE b.id IN (:ids)")
                        .setParameter("ids", target.billIds())
                        .getResultList();
                return rows.size() == 1 && rows.get(0) != null ? rows.get(0).toString() : null;
            }
            if (StringUtils.hasText(target.invoiceId())) {
                List<?> rows = entityManager.createNativeQuery("SELECT i.institute_id FROM invoice i WHERE i.id = :id")
                        .setParameter("id", target.invoiceId())
                        .getResultList();
                return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
            }
        } catch (Exception e) {
            log.warn("collection_rights.institute_lookup_failed: {}", e.getMessage());
            return null;
        }
        return target.instituteId();
    }

    /** The caller's assigned centres that are centres of this institute. */
    private Set<String> centresOf(List<String> links, String instituteId) {
        Set<String> centres = new LinkedHashSet<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT s.suborg_id FROM institute_suborg s"
                                    + " WHERE s.institute_id = :instituteId AND s.suborg_id IN (:links)")
                    .setParameter("instituteId", instituteId)
                    .setParameter("links", links)
                    .getResultList();
            for (Object row : rows) {
                if (row != null) {
                    centres.add(row.toString());
                }
            }
        } catch (Exception e) {
            log.warn("collection_rights.centre_lookup_failed: {}", e.getMessage());
        }
        return centres;
    }

    private boolean within(Set<String> centres, Target target) {
        if (centres.isEmpty() || target == null) {
            return false;
        }
        try {
            if (StringUtils.hasText(target.userPlanId())) {
                return centreScopeGuard.planWithin(centres, target.userPlanId());
            }
            if (target.billIds() != null && !target.billIds().isEmpty()) {
                return centreScopeGuard.billsWithin(centres, target.billIds());
            }
            if (StringUtils.hasText(target.invoiceId())) {
                @SuppressWarnings("unchecked")
                List<Object[]> rows = entityManager.createNativeQuery(
                                "SELECT i.sub_org_id, i.user_id FROM invoice i WHERE i.id = :id")
                        .setParameter("id", target.invoiceId())
                        .getResultList();
                return !rows.isEmpty() && centreScopeGuard.recordWithin(centres,
                        rows.get(0)[0] == null ? null : rows.get(0)[0].toString(),
                        rows.get(0)[1] == null ? null : rows.get(0)[1].toString());
            }
            if (StringUtils.hasText(target.centreId())) {
                return centres.contains(target.centreId());
            }
            return centreScopeGuard.recordWithin(centres, null, target.learnerUserId());
        } catch (Exception e) {
            log.warn("collection_rights.record_lookup_failed: {}", e.getMessage());
            return false;
        }
    }
}
