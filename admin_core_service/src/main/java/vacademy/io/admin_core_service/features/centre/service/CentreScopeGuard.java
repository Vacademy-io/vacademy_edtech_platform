package vacademy.io.admin_core_service.features.centre.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Narrows a centre's staff to their own centre on money and attendance routes. One place, so
 * every route applies the same rule.
 *
 * <p>Applies only in an institute whose {@code CENTRE_SETTING.scopeFinanceToCentre} is true;
 * otherwise every method here is a no-op and nothing is read beyond the setting.
 *
 * <p>Who is narrowed: a caller who holds at least one ACTIVE centre (sub-organisation)
 * assignment in the institute and does not hold ADMIN in it. ADMIN is read from the principal's
 * authorities and the token's roles (the rule in {@link BranchScope}); the root flag is never
 * consulted. Institute admins, platform super admins and staff with no centre assignment are
 * never narrowed.
 *
 * <p>What narrowing means: lists and totals are forced to the caller's centres (intersected
 * with any centre filter they asked for), and a read or write that names a learner, plan, bill,
 * payment or invoice of another centre is refused with 403. A record that carries no centre is
 * judged by its learner: allowed when that learner has a live enrolment in one of the caller's
 * centres.
 *
 * <p>This runs after, never instead of, the institute access checks of the route.
 */
@Slf4j
@Component
public class CentreScopeGuard {

    private static final String SETTING_NODE = "scopeFinanceToCentre";
    /** The settings text of one institute, only when it names {@link #SETTING_NODE}. */
    private static final String SETTING_SQL =
            "SELECT CAST(i.setting_json AS text) FROM institutes i WHERE i.id = :id AND i.setting_json LIKE :mark";
    private static final String REQUEST_KEY = "centreScope.callerCentres.";
    static final String REFUSED = "Access denied: this record belongs to another centre";

    private final BranchScope branchScope;
    private final InstituteAccessValidator instituteAccessValidator;
    private final CentreResolver centreResolver;
    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final ObjectProvider<InstituteRoleUserClient> roleClient;
    private final ObjectMapper objectMapper;

    @PersistenceContext
    private EntityManager entityManager;

    public CentreScopeGuard(BranchScope branchScope, InstituteAccessValidator instituteAccessValidator,
            CentreResolver centreResolver, ObjectProvider<InstituteSettingService> instituteSettingService,
            ObjectProvider<InstituteRoleUserClient> roleClient, ObjectMapper objectMapper) {
        this.branchScope = branchScope;
        this.instituteAccessValidator = instituteAccessValidator;
        this.centreResolver = centreResolver;
        this.instituteSettingService = instituteSettingService;
        this.roleClient = roleClient;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ the rule

    /**
     * {@code CENTRE_SETTING.scopeFinanceToCentre}; false when absent or unreadable.
     *
     * <p>The institute's settings are read as one plain value, and only where they name this
     * setting at all, so the check loads no institute record: a record loaded here would stay
     * with the request and be handed to whatever reads the institute next. Outside a transaction
     * the read uses the same connection pool as the record lookups of this class; inside one it
     * does not write out what is pending there.
     */
    public boolean scopeEnabled(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            Query settings = entityManager.createNativeQuery(SETTING_SQL);
            // A read only: changes pending in a transaction around it are not written out for it.
            settings.setFlushMode(FlushModeType.COMMIT);
            @SuppressWarnings("unchecked")
            List<Object> stored = settings
                    .setParameter("id", instituteId)
                    .setParameter("mark", "%" + SETTING_NODE + "%")
                    .getResultList();
            if (stored.isEmpty() || stored.get(0) == null) {
                return false;
            }
            Institute settingsOnly = new Institute();
            settingsOnly.setId(instituteId);
            settingsOnly.setSetting(stored.get(0).toString());
            Object raw = instituteSettingService.getObject().getSettingData(settingsOnly,
                    SettingKeyEnums.CENTRE_SETTING.name());
            if (raw == null) {
                return false;
            }
            return objectMapper.valueToTree(raw).path(SETTING_NODE).asBoolean(false);
        } catch (Exception e) {
            log.warn("centre_scope.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return false;
        }
    }

    /**
     * The centres the caller is limited to in the institute, or null when the caller is not
     * narrowed (setting off, an admin, or no centre assignment). Never an empty set.
     * {@code instituteId} may be null: the institute of the request's {@code clientId} header
     * is used.
     */
    public Set<String> callerCentres(CustomUserDetails user, String instituteId) {
        String institute = StringUtils.hasText(instituteId) ? instituteId : instituteAccessValidator.clientInstituteId();
        if (user == null || !StringUtils.hasText(user.getUserId()) || !StringUtils.hasText(institute)) {
            return null;
        }
        // Learners and guardians also reach some of these routes; they are never narrowed and
        // must cost nothing here. Decided from the principal alone, before any lookup.
        if (!instituteAccessValidator.isStaffPrincipal(user)) {
            return null;
        }
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        String key = REQUEST_KEY + institute + "." + user.getUserId();
        if (request != null && request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof Optional<?> known) {
            @SuppressWarnings("unchecked")
            Set<String> cached = (Set<String>) known.orElse(null);
            return cached;
        }
        Set<String> centres = resolveCallerCentres(user, institute);
        if (request != null) {
            request.setAttribute(key, Optional.ofNullable(centres), RequestAttributes.SCOPE_REQUEST);
        }
        return centres;
    }

    /**
     * True when the signed-in caller of this request is {@code callerUserId} and holds ADMIN in
     * the institute (or is a platform super admin). Read from the request's principal; false
     * outside a request or when the ids differ.
     */
    public boolean callerIsInstituteAdmin(String callerUserId, String instituteId) {
        if (callerUserId == null || instituteId == null || instituteId.isBlank()) {
            return false;
        }
        try {
            RequestAttributes request = RequestContextHolder.getRequestAttributes();
            Object principal = request == null ? null : request.getAttribute("user", RequestAttributes.SCOPE_REQUEST);
            if (!(principal instanceof CustomUserDetails user) || !callerUserId.equals(user.getUserId())) {
                return false;
            }
            return branchScope.isAdminIn(user, instituteId) || instituteAccessValidator.isPlatformSuperAdmin(user);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Set<String> resolveCallerCentres(CustomUserDetails user, String instituteId) {
        if (!scopeEnabled(instituteId)) {
            return null;
        }
        return assignedCentres(user, instituteId);
    }

    /**
     * The centres the caller is assigned to in the institute, whatever the institute's setting
     * says; null for an admin, a platform super admin, or staff with no centre assignment. For
     * routes that were built with centres in mind and narrow centre staff always.
     */
    public Set<String> assignedCentres(CustomUserDetails user, String instituteId) {
        if (branchScope.isAdminIn(user, instituteId) || instituteAccessValidator.isPlatformSuperAdmin(user)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object> rows = entityManager.createNativeQuery("""
                        SELECT DISTINCT f.suborg_id
                          FROM faculty_subject_package_session_mapping f
                         WHERE f.user_id = :userId
                           AND f.status = 'ACTIVE'
                           AND f.suborg_id IS NOT NULL
                           AND EXISTS (SELECT 1
                                         FROM institute_suborg s
                                        WHERE s.suborg_id = f.suborg_id
                                          AND s.institute_id = :instituteId)
                        """)
                .setParameter("userId", user.getUserId())
                .setParameter("instituteId", instituteId)
                .getResultList();
        Set<String> centres = new LinkedHashSet<>();
        for (Object row : rows) {
            if (row != null && StringUtils.hasText(row.toString())) {
                centres.add(row.toString());
            }
        }
        return centres.isEmpty() ? null : centres;
    }

    /**
     * {@link #assignedCentres} plus the centres the caller's roles are given as a whole in Display
     * Settings ({@code subOrganizations.assignedSubOrgIds}). Null when the caller is not limited,
     * never empty. The caller's roles are looked up only where some role is given centres; if that
     * lookup fails the request fails, since answering "not limited" would show every centre.
     */
    public Set<String> centresOf(CustomUserDetails user, String instituteId) {
        if (branchScope.isAdminIn(user, instituteId) || instituteAccessValidator.isPlatformSuperAdmin(user)) {
            return null;
        }
        Set<String> centres = new LinkedHashSet<>();
        Set<String> own = assignedCentres(user, instituteId);
        if (own != null) {
            centres.addAll(own);
        }
        Object cards = instituteSettingService.getObject().getSettingByInstituteIdAndKey(instituteId,
                "ROLE_DISPLAY_SETTINGS");
        if (cards instanceof Map<?, ?> byRole && byRole.values().stream()
                .anyMatch(card -> !centresOfRoleCard(card).isEmpty())) {
            Set<String> roleIds = roleClient.getObject().findRoleIdsOfUser(instituteId, user.getUserId())
                    .orElseThrow(() -> new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                            "Your access could not be checked just now. Please try again."));
            byRole.forEach((roleId, card) -> {
                if (roleId != null && roleIds.contains(roleId.toString())) {
                    centres.addAll(centresOfRoleCard(card));
                }
            });
        }
        return centres.isEmpty() ? null : centres;
    }

    /** The centres one role's Display Settings card gives it ({@code subOrganizations.assignedSubOrgIds}). */
    public static Set<String> centresOfRoleCard(Object card) {
        Set<String> out = new LinkedHashSet<>();
        if (card instanceof Map<?, ?> map && map.get("subOrganizations") instanceof Map<?, ?> section
                && section.get("assignedSubOrgIds") instanceof List<?> ids) {
            for (Object id : ids) {
                if (id != null && !id.toString().isBlank()) {
                    out.add(id.toString());
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ lists and totals

    /**
     * The {@code sub_org_ids} a list or total must run with for this caller: the requested
     * ones untouched when the caller is not narrowed; otherwise the caller's centres, or the
     * part of the request that lies inside them. A narrowed caller asking only for centres
     * that are not theirs (or for "no centre") gets a filter that matches nothing.
     */
    public List<String> scopedSubOrgIds(CustomUserDetails user, String instituteId, List<String> requested) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null) {
            return requested;
        }
        CentreFilter asked = CentreFilter.of(requested);
        if (asked.isOff()) {
            return new ArrayList<>(centres);
        }
        List<String> allowed = new ArrayList<>();
        for (String centre : centres) {
            if (asked.matches(centre)) {
                allowed.add(centre);
            }
        }
        return allowed.isEmpty() ? List.of(CentreFilter.NO_MATCH) : allowed;
    }

    // ------------------------------------------------------------------ records named by id

    /** Refuses a narrowed caller unless the learner has a live enrolment in one of their centres. */
    public void requireLearner(CustomUserDetails user, String instituteId, String learnerUserId) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null) {
            return;
        }
        if (!centreResolver.learnerInAnyCentre(learnerUserId, centres)) {
            throw new ForbiddenException(REFUSED);
        }
    }

    /**
     * Refuses a narrowed caller unless the record's centre is one of theirs; a record with no
     * centre is judged by its learner ({@link #requireLearner}).
     */
    public void requireRecord(CustomUserDetails user, String instituteId, String recordCentreId,
            String learnerUserId) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null) {
            return;
        }
        if (StringUtils.hasText(recordCentreId)) {
            if (!centres.contains(recordCentreId)) {
                throw new ForbiddenException(REFUSED);
            }
            return;
        }
        if (!centreResolver.learnerInAnyCentre(learnerUserId, centres)) {
            throw new ForbiddenException(REFUSED);
        }
    }

    // ------------------------------------------------------------------ the record rule, for a given set of centres

    /**
     * The record rule on its own, for a caller whose centres are already known: true when the
     * record's centre is one of {@code centres}; a record with no centre is judged by its
     * learner (a live enrolment in one of them). Used by {@link CollectionRights}, which
     * decides who is centre staff by its own rule and must not depend on the scoping setting.
     */
    public boolean recordWithin(Set<String> centres, String recordCentreId, String learnerUserId) {
        if (centres == null || centres.isEmpty()) {
            return false;
        }
        if (StringUtils.hasText(recordCentreId)) {
            return centres.contains(recordCentreId);
        }
        return centreResolver.learnerInAnyCentre(learnerUserId, centres);
    }

    /** {@link #recordWithin} for a plan: its centre as it resolves now, else its learner. False for an unknown plan. */
    public boolean planWithin(Set<String> centres, String userPlanId) {
        Object[] plan = one("SELECT up.user_id, up.id FROM user_plan up WHERE up.id = :id", userPlanId);
        if (plan == null) {
            return false;
        }
        return recordWithin(centres, centreResolver.centreOfPlan(userPlanId), str(plan[0]));
    }

    /** {@link #recordWithin} for every one of these bills. False when none is found. */
    public boolean billsWithin(Set<String> centres, Collection<String> billIds) {
        if (billIds == null || billIds.isEmpty()) {
            return false;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> bills = entityManager.createNativeQuery(
                        "SELECT b.sub_org_id, b.user_plan_id, b.user_id FROM student_fee_payment b WHERE b.id IN (:ids)")
                .setParameter("ids", billIds)
                .getResultList();
        if (bills.isEmpty()) {
            return false;
        }
        for (Object[] bill : bills) {
            String centre = bill[0] != null ? str(bill[0]) : centreResolver.centreOfPlan(str(bill[1]));
            if (!recordWithin(centres, centre, str(bill[2]))) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@link #recordWithin} for many invoices at once: the ids of those within {@code centres}.
     * An invoice goes by its stamped centre; one with no centre is judged by its learner. An id
     * that names no invoice is left out.
     */
    public Set<String> invoicesWithin(Set<String> centres, Collection<String> invoiceIds) {
        Set<String> within = new LinkedHashSet<>();
        if (centres == null || centres.isEmpty() || invoiceIds == null || invoiceIds.isEmpty()) {
            return within;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> invoices = entityManager.createNativeQuery(
                        "SELECT i.id, i.sub_org_id, i.user_id FROM invoice i WHERE i.id IN (:ids)")
                .setParameter("ids", invoiceIds)
                .getResultList();
        Map<String, Boolean> learners = new HashMap<>();
        for (Object[] invoice : invoices) {
            if (within(centres, str(invoice[1]), str(invoice[2]), learners)) {
                within.add(str(invoice[0]));
            }
        }
        return within;
    }

    /**
     * {@link #recordWithin} for many bills at once: the ids of those within {@code centres}. A
     * bill goes by its stamped centre, else its plan's; one with no centre is judged by its
     * learner. An id that names no bill is left out.
     */
    public Set<String> billsWithinEach(Set<String> centres, Collection<String> billIds) {
        Set<String> within = new LinkedHashSet<>();
        if (centres == null || centres.isEmpty() || billIds == null || billIds.isEmpty()) {
            return within;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> bills = entityManager.createNativeQuery(
                        "SELECT b.id, b.sub_org_id, b.user_plan_id, b.user_id FROM student_fee_payment b WHERE b.id IN (:ids)")
                .setParameter("ids", billIds)
                .getResultList();
        List<String> plans = bills.stream().filter(bill -> bill[1] == null && bill[2] != null)
                .map(bill -> str(bill[2])).distinct().toList();
        Map<String, String> planCentres = plans.isEmpty() ? Map.of() : centreResolver.centresOfPlans(plans);
        Map<String, Boolean> learners = new HashMap<>();
        for (Object[] bill : bills) {
            String centre = bill[1] != null ? str(bill[1]) : bill[2] == null ? null : planCentres.get(str(bill[2]));
            if (within(centres, centre, str(bill[3]), learners)) {
                within.add(str(bill[0]));
            }
        }
        return within;
    }

    /** {@link #recordWithin}, asking about each learner once. */
    private boolean within(Set<String> centres, String recordCentreId, String learnerUserId,
            Map<String, Boolean> learners) {
        if (StringUtils.hasText(recordCentreId)) {
            return centres.contains(recordCentreId);
        }
        return learners.computeIfAbsent(learnerUserId == null ? "" : learnerUserId,
                key -> centreResolver.learnerInAnyCentre(learnerUserId, centres));
    }

    /** Refuses a narrowed caller outright, for routes that only work on the whole institute. */
    public void refuseIfNarrowed(CustomUserDetails user, String instituteId, String message) {
        if (callerCentres(user, instituteId) != null) {
            throw new ForbiddenException(message);
        }
    }

    /** {@link #requireRecord} for a plan: its centre as it resolves now, else its learner. */
    public void requirePlan(CustomUserDetails user, String instituteId, String userPlanId) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null) {
            return;
        }
        Object[] plan = one("SELECT up.user_id, up.id FROM user_plan up WHERE up.id = :id", userPlanId);
        if (plan == null) {
            return; // unknown plan: the route's own lookup answers
        }
        requireRecord(user, instituteId, centreResolver.centreOfPlan(userPlanId), str(plan[0]));
    }

    /** {@link #requireRecord} for each bill: its stamped centre, else its plan's, else its learner. */
    public void requireBills(CustomUserDetails user, String instituteId, Collection<String> billIds) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null || billIds == null || billIds.isEmpty()) {
            return;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> bills = entityManager.createNativeQuery(
                        "SELECT b.sub_org_id, b.user_plan_id, b.user_id FROM student_fee_payment b WHERE b.id IN (:ids)")
                .setParameter("ids", billIds)
                .getResultList();
        for (Object[] bill : bills) {
            String centre = bill[0] != null ? str(bill[0]) : centreResolver.centreOfPlan(str(bill[1]));
            requireRecord(user, instituteId, centre, str(bill[2]));
        }
    }

    public void requireBill(CustomUserDetails user, String instituteId, String billId) {
        if (StringUtils.hasText(billId)) {
            requireBills(user, instituteId, List.of(billId));
        }
    }

    /** {@link #requireRecord} for an invoice or receipt. */
    public void requireInvoice(CustomUserDetails user, String instituteId, String invoiceId) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null) {
            return;
        }
        Object[] invoice = one("SELECT i.sub_org_id, i.user_id FROM invoice i WHERE i.id = :id", invoiceId);
        if (invoice == null) {
            return;
        }
        requireRecord(user, instituteId, str(invoice[0]), str(invoice[1]));
    }

    /** {@link #requireRecord} for a payment: its centre, else its plan's, else its learner. */
    public void requirePayment(CustomUserDetails user, String instituteId, String paymentLogId) {
        Set<String> centres = callerCentres(user, instituteId);
        if (centres == null) {
            return;
        }
        Object[] payment = one(
                "SELECT pl.sub_org_id, pl.user_plan_id, pl.user_id FROM payment_log pl WHERE pl.id = :id", paymentLogId);
        if (payment == null) {
            return;
        }
        String centre = payment[0] != null ? str(payment[0]) : centreResolver.centreOfPlan(str(payment[1]));
        requireRecord(user, instituteId, centre, str(payment[2]));
    }

    private Object[] one(String sql, String id) {
        if (!StringUtils.hasText(id)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery(sql).setParameter("id", id).getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }
}
