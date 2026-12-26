package vacademy.io.admin_core_service.features.audience.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Who may use the lead routes on a record (a lead, a lead list, a follow-up, a lead status, a lead
 * tier, the connector of a lead form): someone who works in the institute the record belongs to,
 * which need not be the one the caller has selected ({@link InstituteStaffCheck} says who that
 * is), or a platform super admin. A route for admins asks for ADMIN in that institute. A record
 * that does not exist is left to the route, which answers for it, and every other check of a route
 * stays with the route.
 *
 * <p>{@code security.lead-record.mode} (env SECURITY_LEAD_RECORD_MODE), read at startup:
 * {@code log} (default) lets every request go on and writes
 * {@code LEAD_RECORD_WOULD_REFUSE route=... user=... institute=... reason=... mode=...} for one
 * outside the rule; {@code enforce} writes the same line and refuses before anything is stored or
 * sent; {@code off} does neither. Any other value means log. The institute is the record's, or the
 * one the request gives for what it stores or sends, and the reason one of {@code not_staff},
 * {@code not_admin}, {@code no_institute} (the record carries none) and {@code other_institute}
 * (that institute has a connector for the form). A request with many records gets one line, with
 * the first institute the caller does not work in and {@code outside=... of=...} at its end: how
 * many of the records are outside the rule.
 *
 * <p>The institutes are read by at most one statement per request, on the keys of the records, on
 * the primary database and apart from what the route itself reads. When that fails, {@code log}
 * mode changes no answer and writes {@code LEAD_RECORD_CHECK_FAILED route=... mode=... error=...}
 * with the class of the error; in {@code enforce} mode the error is the answer.
 */
@Slf4j
@Component
public class LeadRecordGuard implements InitializingBean {

    public static final String PROPERTY = "security.lead-record.mode";

    private static final String REFUSED = "Only staff of the institute this record belongs to can do this";

    private final InstituteStaffCheck staff;
    private final RecordInstituteResolver records;
    private final RuleMode mode;

    public LeadRecordGuard(InstituteStaffCheck staff, RecordInstituteResolver records,
                           @Value("${" + PROPERTY + ":log}") String mode) {
        this.staff = staff;
        this.records = records;
        this.mode = RuleMode.of(mode);
    }

    /** What a class that is built without Spring has: the rule is off. */
    public static LeadRecordGuard off() {
        return new LeadRecordGuard(null, null, RuleMode.OFF.toString());
    }

    @Override
    public void afterPropertiesSet() {
        log.info("Lead routes are for staff of the institute the record belongs to: {}={}.", PROPERTY, mode);
    }

    // ── one record: call before anything is stored or sent; 403 in enforce mode ────────────

    public void requireLead(String route, CustomUserDetails user, String leadId) {
        requireLead(route, user, leadId, null);
    }

    /** @param named the institute the request itself gives for what it stores, which is asked too; may be missing */
    public void requireLead(String route, CustomUserDetails user, String leadId, String named) {
        require(route, user, () -> with(named, records.institutesByLead(one(leadId))));
    }

    public void requireList(String route, CustomUserDetails user, String listId) {
        requireList(route, user, listId, null);
    }

    /** @param named the institute the request itself gives for what it sends, which is asked too; may be missing */
    public void requireList(String route, CustomUserDetails user, String listId, String named) {
        require(route, user, () -> with(named, records.institutesByAudience(one(listId))));
    }

    public void requireFollowup(String route, CustomUserDetails user, String followupId) {
        require(route, user, () -> records.institutesByLeadFollowup(one(followupId)));
    }

    public void requireStatus(String route, CustomUserDetails user, String statusId) {
        require(route, user, () -> records.institutesByLeadStatus(one(statusId)));
    }

    public void requireTier(String route, CustomUserDetails user, String tierId) {
        require(route, user, () -> records.institutesByLeadTier(one(tierId)));
    }

    /** For a route that names only an institute. Nothing to ask when it names none. */
    public void requireInstitute(String route, CustomUserDetails user, String instituteId) {
        require(route, user, () -> with(instituteId, Map.of()));
    }

    // ── many records ───────────────────────────────────────────────────────────────────────

    /** All of these lists or none: one outside the rule refuses the request (403) in enforce mode. */
    public void requireLists(String route, CustomUserDetails user, Collection<String> listIds) {
        if (refused(route, user, () -> outside(user, records.institutesByAudience(listIds), true)) != null) {
            throw new ForbiddenException(REFUSED);
        }
    }

    /** The leads among these the request goes on without: none unless in enforce mode. */
    public Set<String> leadsLeftOut(String route, CustomUserDetails user, Collection<String> leadIds) {
        Finding outside = refused(route, user, () -> outside(user, records.institutesByLead(leadIds), true));
        return outside == null ? Set.of() : outside.ids();
    }

    /**
     * {@link #leadsLeftOut} for records the route has loaded with their institutes.
     *
     * @param institutes institute by record id
     */
    public Set<String> leftOut(String route, CustomUserDetails user, Map<String, String> institutes) {
        Finding outside = refused(route, user, () -> outside(user, institutes, true));
        return outside == null ? Set.of() : outside.ids();
    }

    // ── what the route answers itself ──────────────────────────────────────────────────────

    /**
     * True in enforce mode for a caller who is no ADMIN of this institute. To be asked about one
     * who passes the route's own check.
     */
    public boolean refusesAsAdmin(String route, CustomUserDetails user, String instituteId) {
        return refused(route, user, () -> staff.isAdminIn(user, instituteId) ? null
                : new Finding(instituteId, "not_admin", Set.of(), "")) != null;
    }

    /**
     * True in enforce mode for an ADMIN of this institute, whichever one is selected. To be asked
     * about one who does not pass the route's own check; writes no line.
     */
    public boolean admitsAsAdmin(CustomUserDetails user, String instituteId) {
        return mode == RuleMode.ENFORCE && staff.isAdminIn(user, instituteId);
    }

    /**
     * True in enforce mode when a lead form stays with the connector another institute has for it.
     * The form moves to {@code instituteId} only once it is disconnected there, and for a caller
     * who works in both institutes, or for a platform super admin.
     *
     * @param holder    the institute of the stored connector of this form
     * @param connected whether that connector is in use
     */
    public boolean refusesForm(String route, CustomUserDetails user, String holder, boolean connected,
                               String instituteId) {
        return refused(route, user, () -> {
            boolean moves = Objects.equals(holder, instituteId) || staff.isPlatformSuperAdmin(user)
                    || !connected && staff.worksIn(user, holder);
            return moves ? null : new Finding(holder, "other_institute", Set.of(), "");
        }) != null;
    }

    // ── the rule ───────────────────────────────────────────────────────────────────────────

    /** Why a request is outside the rule: what its line says and which of its records are. */
    private record Finding(String institute, String reason, Set<String> ids, String counts) {
    }

    private void require(String route, CustomUserDetails user, Supplier<Map<String, String>> institutes) {
        if (refused(route, user, () -> outside(user, institutes.get(), false)) != null) {
            throw new ForbiddenException(REFUSED);
        }
    }

    /** What {@code rule} finds, once its line is written; null when the request goes on. */
    private Finding refused(String route, CustomUserDetails user, Supplier<Finding> rule) {
        if (mode == RuleMode.OFF) {
            return null;
        }
        Finding outside;
        try {
            outside = rule.get();
        } catch (RuntimeException e) {
            if (mode == RuleMode.ENFORCE) {
                throw e;
            }
            log.warn("LEAD_RECORD_CHECK_FAILED route={} mode={} error={}", route, mode, e.getClass().getSimpleName());
            return null; // log mode changes no answer, not even when a lookup fails
        }
        if (outside == null) {
            return null;
        }
        log.info("LEAD_RECORD_WOULD_REFUSE route={} user={} institute={} reason={} mode={}{}", route,
                InstituteStaffCheck.logId(user == null ? null : user.getUserId()),
                InstituteStaffCheck.logId(outside.institute()), outside.reason(), mode, outside.counts());
        return mode == RuleMode.ENFORCE ? outside : null;
    }

    /**
     * The records whose institute the caller does not work in; null when there is none. Each
     * institute is asked once, however many records it has.
     */
    private Finding outside(CustomUserDetails user, Map<String, String> institutes, boolean many) {
        Map<String, Boolean> works = new HashMap<>();
        Set<String> ids = new LinkedHashSet<>();
        institutes.forEach((id, institute) -> {
            if (!works.computeIfAbsent(institute, asked -> staff.worksIn(user, asked))) {
                ids.add(id);
            }
        });
        if (ids.isEmpty()) {
            return null;
        }
        String institute = ids.stream().map(institutes::get).filter(Objects::nonNull).findFirst().orElse(null);
        return new Finding(institute, institute == null ? "no_institute" : "not_staff", ids,
                many ? " outside=" + ids.size() + " of=" + institutes.size() : "");
    }

    /** These records and, when the request names an institute, that one too, standing for itself. */
    private static Map<String, String> with(String named, Map<String, String> institutes) {
        if (!StringUtils.hasText(named)) {
            return institutes;
        }
        Map<String, String> all = new LinkedHashMap<>(institutes);
        all.put(named, named);
        return all;
    }

    private static Collection<String> one(String id) {
        return Collections.singletonList(id);
    }
}
