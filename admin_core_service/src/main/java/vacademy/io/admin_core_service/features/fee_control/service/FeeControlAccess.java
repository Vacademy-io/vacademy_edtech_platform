package vacademy.io.admin_core_service.features.fee_control.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.centre.service.CollectionRights;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.fee_control.dto.FeeControlMeDTO;
import vacademy.io.admin_core_service.features.fee_control.repository.FeeDayQuery;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who may do what in an institute's fee controls. The one place: the day close, refund and
 * lock routes ask here, and so does the "what may I do" answer the screens read, so a screen
 * never offers what a route would refuse.
 *
 * <p>The people:
 * <ul>
 *   <li>the institute's admin (the ADMIN authority minted for the institute);</li>
 *   <li>someone who decides requests ({@link FeeApprovals});</li>
 *   <li>staff of a centre whom the institute lets record payments for it
 *       ({@link CollectionRights}, RECORD_PAYMENT): "collecting staff" of that centre.</li>
 * </ul>
 * Day close: the admin for every centre and the institute itself, collecting staff for their
 * own centre. Reading refunds: the same people, and someone who decides (within the centres
 * they are limited to). The root-user flag is never read.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FeeControlAccess {

    private static final List<String> ACTIVE = List.of("ACTIVE");

    private final FeeControlGuard feeControlGuard;
    private final FeeApprovals feeApprovals;
    private final InstituteAccessValidator instituteAccessValidator;
    private final CentreScopeGuard centreScopeGuard;
    private final CollectionRights collectionRights;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;

    @PersistenceContext
    private EntityManager entityManager;

    // ------------------------------------------------------------------ the caller

    /** Membership of the institute with no root-flag bypass, and a staff principal; refuses with 403. */
    public void requireStaffOf(CustomUserDetails user, String instituteId) {
        instituteAccessValidator.requireInstituteMember(user, instituteId);
        if (!instituteAccessValidator.isStaffPrincipal(user)) {
            throw new ForbiddenException("Access denied: staff only");
        }
    }

    /** {@link #requireStaffOf} as a question. */
    public boolean isStaffOf(CustomUserDetails user, String instituteId) {
        if (user == null || !StringUtils.hasText(instituteId)) {
            return false;
        }
        try {
            requireStaffOf(user, instituteId);
            return true;
        } catch (RuntimeException refused) {
            return false;
        }
    }

    /** ADMIN among the caller's authorities, minted for this institute. */
    public boolean isAdmin(CustomUserDetails user, String instituteId) {
        return InstituteAccessValidator.isAdminPrincipalOf(user, instituteId);
    }

    // ------------------------------------------------------------------ centres

    /** The institute's centres, id to name, in name order. */
    public Map<String, String> centresOf(String instituteId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                        SELECT s.suborg_id, COALESCE(NULLIF(TRIM(i.name), ''), NULLIF(TRIM(s.name), ''), s.suborg_id)
                          FROM institute_suborg s
                          LEFT JOIN institutes i ON i.id = s.suborg_id
                         WHERE s.institute_id = :instituteId
                         ORDER BY 2, 1
                        """)
                .setParameter("instituteId", instituteId)
                .getResultList();
        Map<String, String> centres = new LinkedHashMap<>();
        for (Object[] row : rows) {
            if (row[0] != null && StringUtils.hasText(row[0].toString())) {
                centres.putIfAbsent(row[0].toString(), row[1] == null ? row[0].toString() : row[1].toString());
            }
        }
        return centres;
    }

    /**
     * The centres of the institute the caller is collecting staff of: holds an active
     * assignment there and the institute lets its centres record payments. Empty for everyone
     * else, the admin included (the admin's reach is not through a centre).
     */
    public Set<String> collectingCentres(CustomUserDetails user, String instituteId, Set<String> instituteCentres) {
        Set<String> out = new LinkedHashSet<>();
        if (user == null || instituteCentres.isEmpty()) {
            return out;
        }
        List<String> own;
        try {
            own = facultyMappingRepository.findDistinctSubOrgIdsByUserAndLinkage(user.getUserId(), ACTIVE);
        } catch (RuntimeException e) {
            own = List.of();
        }
        for (String centre : own == null ? List.<String>of() : own) {
            if (instituteCentres.contains(centre) && isCollectingStaffOf(user, instituteId, centre)) {
                out.add(centre);
            }
        }
        return out;
    }

    private boolean isCollectingStaffOf(CustomUserDetails user, String instituteId, String centre) {
        return collectionRights.centreStaffMay(user.getUserId(), CollectionRights.Action.RECORD_PAYMENT,
                CollectionRights.Target.centre(instituteId, centre));
    }

    // ------------------------------------------------------------------ day close

    /**
     * Whether the caller (already known to be staff of the institute) may preview and close the
     * days of {@code centre}; null is the institute itself.
     */
    public boolean mayCloseDay(CustomUserDetails user, String instituteId, String centre) {
        if (isAdmin(user, instituteId)) {
            return true;
        }
        return centre != null && isCollectingStaffOf(user, instituteId, centre);
    }

    /**
     * The centres whose days the caller may close and list, as keys
     * ({@link FeeDayQuery#INSTITUTE_ITSELF} for the institute itself). Empty when there are none.
     */
    public Set<String> closableCentres(CustomUserDetails user, String instituteId) {
        Set<String> all = centresOf(instituteId).keySet();
        Set<String> allowed = new LinkedHashSet<>();
        if (isAdmin(user, instituteId)) {
            allowed.add(FeeDayQuery.INSTITUTE_ITSELF);
            allowed.addAll(all);
        } else {
            allowed.addAll(collectingCentres(user, instituteId, all));
        }
        return allowed;
    }

    /** Only the institute's admin reopens a closed day. */
    public boolean mayReopenDay(CustomUserDetails user, String instituteId) {
        return isAdmin(user, instituteId);
    }

    // ------------------------------------------------------------------ refunds

    /**
     * What the caller may read of the institute's refunds and collections: everything, or the
     * records of some centres, or nothing.
     */
    public record RefundView(boolean all, Set<String> centres) {

        static final RefundView NONE = new RefundView(false, Set.of());
        static final RefundView ALL = new RefundView(true, Set.of());

        public boolean none() {
            return !all && centres.isEmpty();
        }
    }

    /** The caller's {@link RefundView}; the caller is already known to be staff of the institute. */
    public RefundView refundView(CustomUserDetails user, String instituteId) {
        if (isAdmin(user, instituteId)) {
            return RefundView.ALL;
        }
        Set<String> centres = new LinkedHashSet<>();
        if (feeApprovals.mayDecide(user, instituteId)) {
            Set<String> limitedTo = centreScopeGuard.callerCentres(user, instituteId);
            if (limitedTo == null) {
                return RefundView.ALL;
            }
            centres.addAll(limitedTo);
        }
        centres.addAll(collectingCentres(user, instituteId, centresOf(instituteId).keySet()));
        return centres.isEmpty() ? RefundView.NONE : new RefundView(false, centres);
    }

    /** {@link #refundView}, refusing with 403 when it is nothing. */
    public RefundView requireRefundView(CustomUserDetails user, String instituteId) {
        RefundView view = refundView(user, instituteId);
        if (view.none()) {
            throw new ForbiddenException("Access denied: you cannot see refunds of this institute");
        }
        return view;
    }

    /** Whether a record of {@code recordCentreId} (null: judged by its learner) lies inside the view. */
    public boolean covers(RefundView view, String recordCentreId, String learnerUserId) {
        if (view.all()) {
            return true;
        }
        return !view.centres().isEmpty() && centreScopeGuard.recordWithin(view.centres(), recordCentreId, learnerUserId);
    }

    /**
     * Whether the caller could ask for a refund or mark a payment returned on some payment:
     * what {@link CollectionRights} answers before it looks at a particular record. The admin
     * and staff with no centre assignment may; a centre's staff only where they collect.
     */
    public boolean mayRecordSomewhere(CustomUserDetails user, String instituteId) {
        if (isAdmin(user, instituteId) || !collectionRights.isCentreStaff(user.getUserId())) {
            return true;
        }
        return !collectingCentres(user, instituteId, centresOf(instituteId).keySet()).isEmpty();
    }

    // ------------------------------------------------------------------ what may I do

    /**
     * The caller's rights in one answer. Never refuses: a caller who is not staff of the
     * institute, or an unknown institute, gets every flag false. Works with every switch off.
     */
    public FeeControlMeDTO me(CustomUserDetails user, String instituteId) {
        FeeControlMeDTO me = FeeControlMeDTO.builder().instituteId(instituteId).build();
        try {
            if (!isStaffOf(user, instituteId)) {
                return me;
            }
            FeeControlSettings.Values settings = feeControlGuard.settingsOf(instituteId);
            boolean admin = isAdmin(user, instituteId);
            me.setCanManageLock(admin);
            me.setCanDecide(feeApprovals.mayDecide(user, instituteId));
            if (settings.dayClose()) {
                Map<String, String> names = centresOf(instituteId);
                List<FeeControlMeDTO.Centre> centres = new ArrayList<>();
                for (String centre : closableCentres(user, instituteId)) {
                    if (FeeDayQuery.INSTITUTE_ITSELF.equals(centre)) {
                        me.setCanCloseInstituteLevel(true);
                    } else {
                        centres.add(new FeeControlMeDTO.Centre(centre, names.getOrDefault(centre, centre)));
                    }
                }
                me.setCloseCentres(centres);
                me.setCanReopenDay(mayReopenDay(user, instituteId));
            }
            if (settings.refunds()) {
                me.setCanViewRefunds(!refundView(user, instituteId).none());
                me.setCanRequestRefund(mayRecordSomewhere(user, instituteId));
            }
        } catch (RuntimeException e) {
            // A read that failed leaves what was not established as false: nothing is offered
            // that was not confirmed.
            log.warn("fee_control.me_failed instituteId={}: {}", instituteId, e.getMessage());
        }
        return me;
    }
}
