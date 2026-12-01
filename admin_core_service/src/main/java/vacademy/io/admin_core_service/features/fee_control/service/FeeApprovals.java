package vacademy.io.admin_core_service.features.fee_control.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.centre.service.CentreSettings;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Who decides a fee concession request or a refund, and how much may be taken off a plan's fee
 * without asking. One place, so every route answers the same way.
 *
 * <p>Applies to discounts only while the institute has {@code FEE_CONTROL_SETTING.discountApproval}
 * on; refunds always use it. With the setting off nothing here is consulted for a discount.
 *
 * <p>Who decides: a staff member holding one of {@code FEE_ADJUSTMENT_SETTINGS.approvalRoles};
 * when that list is empty, the institute's admin ({@link #isDecidingAdmin}). A caller limited to
 * their own centres ({@link CentreScopeGuard#callerCentres}) decides only for records of those
 * centres. {@code is_root_user} is never read.
 *
 * <p>Direct discounts (a plan discount, an instalment discount or lowered amount, the terms set
 * at enrolment): someone who decides is not limited. Anyone else may take off at most
 * {@code discountAutoApprovePercent} of the plan's fee in total, and centre staff no more than
 * the institute's centre limit when that is lower; above it the change is refused and the way
 * forward is a concession request.
 */
@Slf4j
@Component
public class FeeApprovals {

    static final String ADJUSTMENT_SETTING = "FEE_ADJUSTMENT_SETTINGS";
    static final String APPROVAL_ROLES = "approvalRoles";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Set while an enrolment's terms are being applied: the check runs once, on the outcome. */
    private static final ThreadLocal<Integer> DEFERRED = new ThreadLocal<>();

    private final FeeControlGuard feeControlGuard;
    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final InstituteAccessValidator instituteAccessValidator;
    private final CentreScopeGuard centreScopeGuard;
    private final CollectionRights collectionRights;
    private final CentreSettings centreSettings;
    private final ObjectMapper objectMapper;

    public FeeApprovals(FeeControlGuard feeControlGuard, ObjectProvider<InstituteSettingService> instituteSettingService,
            InstituteAccessValidator instituteAccessValidator, CentreScopeGuard centreScopeGuard,
            CollectionRights collectionRights, CentreSettings centreSettings, ObjectMapper objectMapper) {
        this.feeControlGuard = feeControlGuard;
        this.instituteSettingService = instituteSettingService;
        this.instituteAccessValidator = instituteAccessValidator;
        this.centreScopeGuard = centreScopeGuard;
        this.collectionRights = collectionRights;
        this.centreSettings = centreSettings;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ who decides

    /** Whether the institute routes discounts through approval. One cheap read, shared per request. */
    public boolean discountApprovalOn(String instituteId) {
        return feeControlGuard.settingsOf(instituteId).discountApproval();
    }

    /** True when the caller decides requests of this institute (any centre they are not limited away from). */
    public boolean mayDecide(CustomUserDetails user, String instituteId) {
        if (user == null || !StringUtils.hasText(instituteId) || !principalIsStaffOf(user, instituteId)) {
            return false;
        }
        return decides(approvalRoles(instituteId), authorityNames(user), isDecidingAdmin(user, instituteId));
    }

    /**
     * {@link #mayDecide} for one record: a caller limited to their own centres decides only when
     * the record is of one of them (a record with no centre is judged by its learner).
     */
    public boolean mayDecideFor(CustomUserDetails user, String instituteId, String recordCentreId,
            String learnerUserId) {
        if (!mayDecide(user, instituteId)) {
            return false;
        }
        Set<String> centres = centreScopeGuard.callerCentres(user, instituteId);
        return centres == null || centreScopeGuard.recordWithin(centres, recordCentreId, learnerUserId);
    }

    /** {@link #mayDecideFor}, refusing with 403. */
    public void requireMayDecideFor(CustomUserDetails user, String instituteId, String recordCentreId,
            String learnerUserId) {
        if (!mayDecideFor(user, instituteId, recordCentreId, learnerUserId)) {
            throw new ForbiddenException("Access denied: you cannot approve or reject this request");
        }
    }

    /** The person who raised a request does not decide it. */
    public static void requireNotOwnRequest(CustomUserDetails decider, String requestedByUserId) {
        if (decider != null && StringUtils.hasText(requestedByUserId)
                && requestedByUserId.equals(decider.getUserId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "A request cannot be approved or rejected by the person who raised it.");
        }
    }

    /**
     * The rule itself. With roles configured, holding one of them decides and nothing else does;
     * with none configured, the institute's admin decides.
     */
    static boolean decides(List<String> approvalRoles, Collection<String> authorities, boolean decidingAdmin) {
        if (approvalRoles == null || approvalRoles.isEmpty()) {
            return decidingAdmin;
        }
        for (String role : approvalRoles) {
            for (String authority : authorities) {
                if (role != null && authority != null && role.trim().equalsIgnoreCase(authority.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Who counts as the institute's admin when no approval roles are configured: a caller
     * holding the ADMIN authority for this institute.
     *
     * <p>This is the one place that definition lives. An institute that wants a narrower one
     * (for example an ADMIN who holds no centre assignment, {@link CollectionRights#isCentreStaff})
     * changes it here, and every concession and refund decision follows.
     */
    boolean isDecidingAdmin(CustomUserDetails user, String instituteId) {
        return InstituteAccessValidator.isAdminPrincipalOf(user, instituteId);
    }

    /** The configured approval roles; empty when none are saved or they cannot be read. */
    public List<String> approvalRoles(String instituteId) {
        List<String> roles = new ArrayList<>();
        try {
            Object raw = instituteSettingService.getObject().getSettingByInstituteIdAndKey(instituteId,
                    ADJUSTMENT_SETTING);
            if (raw == null) {
                return roles;
            }
            JsonNode node = objectMapper.valueToTree(raw).path(APPROVAL_ROLES);
            if (node.isArray()) {
                for (JsonNode role : node) {
                    if (role.isTextual() && StringUtils.hasText(role.asText())) {
                        roles.add(role.asText().trim());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("fee_approvals.roles_read_failed instituteId={}: {}", instituteId, e.getMessage());
        }
        return roles;
    }

    // ------------------------------------------------------------------ direct discounts

    /**
     * Asked before a direct discount is written. Refuses, while approval is on, a change that
     * lowers what the plan is billed at and leaves more than the free limit taken off, unless
     * the signed-in caller decides for this plan.
     *
     * @param gross     the plan's fee before any discount
     * @param netBefore what the plan is billed at now
     * @param netAfter  what it would be billed at
     */
    public void requireDirectDiscountAllowed(String instituteId, String userPlanId, BigDecimal gross,
            BigDecimal netBefore, BigDecimal netAfter) {
        if (DEFERRED.get() != null) {
            return;
        }
        check(instituteId, userPlanId, gross, netBefore, netAfter);
    }

    /**
     * Runs {@code terms} (an enrolment's instalment amounts and discount, applied one by one)
     * with the per-change check off, so amounts moved between instalments are not judged
     * half-way; the caller then asks {@link #requireEnrolmentTermsAllowed} about the outcome.
     * While it runs the changes are not booked to the learner's account ledger either: the
     * caller books the outcome once it has been allowed, so a refusal leaves no entry behind.
     */
    public void applyingEnrolmentTerms(Runnable terms) {
        Integer depth = DEFERRED.get();
        DEFERRED.set(depth == null ? 1 : depth + 1);
        try {
            terms.run();
        } finally {
            if (depth == null) {
                DEFERRED.remove();
            } else {
                DEFERRED.set(depth);
            }
        }
    }

    /** True while {@link #applyingEnrolmentTerms} is running on this thread. */
    public static boolean applyingEnrolmentTerms() {
        return DEFERRED.get() != null;
    }

    /** The check on what an enrolment's terms came to, against the plan as its bills were generated. */
    public void requireEnrolmentTermsAllowed(String instituteId, String userPlanId, BigDecimal gross,
            BigDecimal netBefore, BigDecimal netAfter) {
        check(instituteId, userPlanId, gross, netBefore, netAfter);
    }

    /**
     * A percent discount named in an enrolment request, asked before anything is created. A
     * flat or per-instalment discount is judged once the bills exist.
     */
    public void requireEnrolmentPercentAllowed(String instituteId, String centreId, BigDecimal percent) {
        if (percent == null || percent.signum() <= 0 || !StringUtils.hasText(instituteId)
                || !discountApprovalOn(instituteId)) {
            return;
        }
        CustomUserDetails caller = caller();
        if (caller == null || !instituteAccessValidator.isStaffPrincipal(caller)) {
            return;
        }
        if (mayDecide(caller, instituteId)) {
            Set<String> centres = centreScopeGuard.callerCentres(caller, instituteId);
            if (centres == null || (StringUtils.hasText(centreId) && centres.contains(centreId))) {
                return;
            }
        }
        refuse(directDiscountRefusal(freeLimit(caller, instituteId), percent));
    }

    /** {@link #requireEnrolmentPercentAllowed(String, String, BigDecimal)} for the discount an enrolment names. */
    public void requireEnrolmentPercentAllowed(String instituteId, String centreId,
            vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO discount) {
        if (discount == null || discount.getValue() == null
                || !vacademy.io.admin_core_service.features.fee_management.dto.DiscountSpecDTO.TYPE_PERCENTAGE
                        .equalsIgnoreCase(discount.getType())) {
            return;
        }
        requireEnrolmentPercentAllowed(instituteId, centreId, BigDecimal.valueOf(discount.getValue()));
    }

    private void check(String instituteId, String userPlanId, BigDecimal gross, BigDecimal netBefore,
            BigDecimal netAfter) {
        if (!StringUtils.hasText(instituteId) || netBefore == null || netAfter == null
                || netAfter.compareTo(netBefore) >= 0) {
            return; // nothing is being taken off
        }
        if (!discountApprovalOn(instituteId)) {
            return;
        }
        CustomUserDetails caller = caller();
        if (caller == null || !instituteAccessValidator.isStaffPrincipal(caller)) {
            return; // not a staff request: a scheduled job or the learner's own checkout
        }
        if (mayDecide(caller, instituteId)) {
            Set<String> centres = centreScopeGuard.callerCentres(caller, instituteId);
            if (centres == null || centreScopeGuard.planWithin(centres, userPlanId)) {
                return;
            }
        }
        refuse(directDiscountRefusal(freeLimit(caller, instituteId), percentOff(gross, netAfter)));
    }

    /** What may be taken off without a request: the free limit, and for centre staff the centre limit when lower. */
    private BigDecimal freeLimit(CustomUserDetails caller, String instituteId) {
        BigDecimal free = feeControlGuard.settingsOf(instituteId).discountAutoApprovePercent();
        BigDecimal centre = collectionRights.isCentreStaff(caller.getUserId())
                ? centreSettings.of(instituteId).centreMaxDiscountPercent() : null;
        return effectiveLimit(free, centre);
    }

    /** The lower of the free limit and, when the caller is centre staff, the centre limit. */
    static BigDecimal effectiveLimit(BigDecimal freePercent, BigDecimal centrePercent) {
        BigDecimal free = freePercent == null || freePercent.signum() < 0 ? BigDecimal.ZERO : freePercent;
        if (centrePercent == null) {
            return free;
        }
        return free.min(centrePercent.max(BigDecimal.ZERO));
    }

    /** What is taken off a plan, as a percent of its fee before any discount; 100 when that fee is zero. */
    static BigDecimal percentOff(BigDecimal gross, BigDecimal net) {
        if (gross == null || gross.signum() <= 0) {
            return HUNDRED;
        }
        BigDecimal off = gross.subtract(net == null ? BigDecimal.ZERO : net);
        if (off.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return off.multiply(HUNDRED).divide(gross, 4, RoundingMode.UP);
    }

    /** Why a direct discount of {@code percent} is refused under {@code limit}, or null. */
    static String directDiscountRefusal(BigDecimal limit, BigDecimal percent) {
        if (percent == null || limit == null || percent.compareTo(limit) <= 0) {
            return null;
        }
        String given = percent.setScale(2, RoundingMode.UP).stripTrailingZeros().toPlainString();
        String allowed = limit.stripTrailingZeros().toPlainString();
        return limit.signum() == 0
                ? "A discount needs approval. Raise a concession request instead."
                : "This takes " + given + "% off the plan's fee; up to " + allowed
                        + "% can be given without approval. Raise a concession request for more.";
    }

    private static void refuse(String reason) {
        if (reason != null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, reason);
        }
    }

    // ------------------------------------------------------------------ the caller

    /** The signed-in caller of this request, or null outside one. */
    static CustomUserDetails caller() {
        try {
            RequestAttributes request = RequestContextHolder.getRequestAttributes();
            Object principal = request == null ? null : request.getAttribute("user", RequestAttributes.SCOPE_REQUEST);
            return principal instanceof CustomUserDetails user ? user : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A staff principal whose authorities were minted for this institute (the request's clientId). */
    private boolean principalIsStaffOf(CustomUserDetails user, String instituteId) {
        return instituteAccessValidator.isStaffPrincipal(user)
                && instituteId.equals(instituteAccessValidator.clientInstituteId());
    }

    private static List<String> authorityNames(CustomUserDetails user) {
        List<String> names = new ArrayList<>();
        if (user.getAuthorities() != null) {
            for (GrantedAuthority authority : user.getAuthorities()) {
                if (authority != null && authority.getAuthority() != null) {
                    names.add(authority.getAuthority());
                }
            }
        }
        return names;
    }
}
