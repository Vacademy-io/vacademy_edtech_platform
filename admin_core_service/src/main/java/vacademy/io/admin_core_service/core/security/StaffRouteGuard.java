package vacademy.io.admin_core_service.core.security;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Route checks for staff-only and record-scoped routes, on top of
 * {@link InstituteAccessValidator} and {@link RecordInstituteResolver}.
 *
 * <p>Methods named {@code staff...} apply {@link InstituteAccessValidator#requireStaffPrincipal}
 * and then the record check ({@link InstituteAccessValidator#guardRecord}); methods named
 * {@code staged...} apply the record check only. The record check is governed by
 * {@code security.institute-guards.enforce} and {@code security.institute-guards.enforce-institutes}.
 */
@Component
public class StaffRouteGuard {

    private final InstituteAccessValidator validator;
    private final RecordInstituteResolver records;
    private final GuardianAccessGuard guardianAccessGuard;

    public StaffRouteGuard(InstituteAccessValidator validator, RecordInstituteResolver records,
                           GuardianAccessGuard guardianAccessGuard) {
        this.validator = validator;
        this.records = records;
        this.guardianAccessGuard = guardianAccessGuard;
    }

    public RecordInstituteResolver records() {
        return records;
    }

    public InstituteAccessValidator validator() {
        return validator;
    }

    // ------------------------------------------------------------------ staff: now + staged

    /** The caller must be institute staff. No record check. */
    public void staff(String route, CustomUserDetails user) {
        validator.requireStaffPrincipal(route, user);
    }

    /** Staff now; staged: staff of {@code instituteId}, the institute the request itself names. */
    public void staffOfInstitute(String route, CustomUserDetails user, String instituteId) {
        validator.guardStaffOfInstitute(route, user, instituteId);
    }

    /** {@link #staffOfInstitute} for a route with an earlier check, which keeps running while staged. */
    public void staffOfInstitute(String route, CustomUserDetails user, String instituteId, Runnable previousCheck) {
        validator.requireStaffPrincipal(route, user);
        stagedStaffOfInstitute(route, user, instituteId, previousCheck);
    }

    /** Staff now; staged: staff of every institute {@code recordInstitutes} resolves. */
    public void staffOf(String route, CustomUserDetails user, Supplier<? extends Collection<String>> recordInstitutes) {
        validator.guardStaffOfRecord(route, user, recordInstitutes);
    }

    public void staffOfUserPlan(String route, CustomUserDetails user, String userPlanId) {
        staffOf(route, user, () -> records.ofUserPlan(userPlanId));
    }

    public void staffOfUserPlans(String route, CustomUserDetails user, Collection<String> userPlanIds) {
        staffOf(route, user, () -> records.ofUserPlans(userPlanIds));
    }

    public void staffOfPaymentLog(String route, CustomUserDetails user, String paymentLogId) {
        staffOf(route, user, () -> records.ofPaymentLog(paymentLogId));
    }

    public void staffOfBill(String route, CustomUserDetails user, String studentFeePaymentId) {
        staffOf(route, user, () -> records.ofBill(studentFeePaymentId));
    }

    public void staffOfPaymentOption(String route, CustomUserDetails user, String cpoId) {
        staffOf(route, user, () -> records.ofPaymentOption(cpoId));
    }

    public void staffOfFeeType(String route, CustomUserDetails user, String feeTypeId) {
        staffOf(route, user, () -> records.ofFeeType(feeTypeId));
    }

    /** Staff now; staged: staff of an institute each of these batches belongs to. */
    public void staffOfPackageSessions(String route, CustomUserDetails user, Collection<String> packageSessionIds) {
        staffOf(route, user, batches(packageSessionIds, null));
    }

    /**
     * {@link #staffOfPackageSessions}; when the request names no batch the staged check runs
     * against {@code fallbackInstituteId}, the institute the request names.
     */
    public void staffOfPackageSessions(String route, CustomUserDetails user, Collection<String> packageSessionIds,
                                       String fallbackInstituteId) {
        staffOf(route, user, batches(packageSessionIds, fallbackInstituteId));
    }

    public void staffOfPackageSession(String route, CustomUserDetails user, String packageSessionId) {
        staffOf(route, user, batches(packageSessionId == null ? null : List.of(packageSessionId), null));
    }

    /**
     * Staff of every institute a learner list is asked for; with none named, the caller's own
     * ({@code clientId}) institute, which is also what the list must then be limited to.
     *
     * @return the institutes to list
     */
    public List<String> staffOfListedInstitutes(CustomUserDetails user, Collection<String> instituteIds) {
        List<String> listed = instituteIds == null ? List.of()
                : instituteIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (listed.isEmpty()) {
            listed = StringUtils.hasText(validator.clientInstituteId())
                    ? List.of(validator.clientInstituteId()) : List.of();
        }
        if (listed.isEmpty()) {
            throw new ForbiddenException("Access denied: no institute named");
        }
        listed.forEach(institute -> validator.requireStaffAccess(user, institute));
        return listed;
    }

    /** Staff now; staged: staff of an institute the learner is enrolled in. */
    public void staffOfLearner(String route, CustomUserDetails user, String learnerUserId) {
        staffOf(route, user, anyOf(() -> records.ofLearner(learnerUserId)));
    }

    /**
     * Staged, for a listing of learners the request does not tie to an institute: staff of an
     * institute at least one of them is enrolled in. Nothing to check for an empty listing.
     */
    public void stagedStaffOfAnyLearner(String route, CustomUserDetails user, Collection<String> learnerUserIds) {
        if (learnerUserIds == null || learnerUserIds.isEmpty()) {
            return;
        }
        stagedStaffOf(route, user, anyOf(() -> records.ofLearners(learnerUserIds)), null);
    }

    public void staffOfLiveSession(String route, CustomUserDetails user, String sessionId) {
        staffOf(route, user, () -> records.ofLiveSession(sessionId));
    }

    /** Staff now; staged: staff of the institute of the class, named by session id, schedule id or both. */
    public void staffOfLiveClass(String route, CustomUserDetails user, String sessionId, String scheduleId) {
        staffOf(route, user, () -> records.ofLiveClass(sessionId, scheduleId));
    }

    public void staffOfAudienceResponse(String route, CustomUserDetails user, String audienceResponseId) {
        staffOf(route, user, () -> records.ofAudienceResponse(audienceResponseId));
    }

    public void staffOfApplicant(String route, CustomUserDetails user, String applicantId) {
        staffOf(route, user, () -> records.ofApplicant(applicantId));
    }

    // ------------------------------------------------------------------ staged only

    /** Staged: staff of every institute {@code recordInstitutes} resolves; {@code previousCheck} may be null. */
    public void stagedStaffOf(String route, CustomUserDetails user,
                              Supplier<? extends Collection<String>> recordInstitutes, Runnable previousCheck) {
        validator.guardRecord(route, user, recordInstitutes, validator::requireInstituteStaffOrSuperAdmin,
                previousCheck);
    }

    public void stagedStaffOfInstitute(String route, CustomUserDetails user, String instituteId,
                                       Runnable previousCheck) {
        stagedStaffOf(route, user, () -> named(instituteId), previousCheck);
    }

    /** Staged: staff of an institute the batch belongs to. */
    public void stagedStaffOfPackageSession(String route, CustomUserDetails user, String packageSessionId) {
        stagedStaffOf(route, user, batches(packageSessionId == null ? null : List.of(packageSessionId), null), null);
    }

    public void stagedStaffOfLiveSession(String route, CustomUserDetails user, String sessionId) {
        stagedStaffOf(route, user, () -> records.ofLiveSession(sessionId), null);
    }

    public void stagedStaffOfLiveClass(String route, CustomUserDetails user, String sessionId, String scheduleId) {
        stagedStaffOf(route, user, () -> records.ofLiveClass(sessionId, scheduleId), null);
    }

    public void stagedStaffOfUserPlan(String route, CustomUserDetails user, String userPlanId,
                                      Runnable previousCheck) {
        stagedStaffOf(route, user, () -> records.ofUserPlan(userPlanId), previousCheck);
    }

    /** Staged: a member (learner or staff) of {@code instituteId}. */
    public void stagedMemberOfInstitute(String route, CustomUserDetails user, String instituteId) {
        validator.guardRecord(route, user, () -> named(instituteId),
                validator::requireInstituteMemberOrSuperAdmin, null);
    }

    /**
     * {@link #stagedMemberOfInstitute}, where a member of the parent institute (the request's
     * {@code clientId}) may also read a sub-organization linked under it. For the basic
     * details of a branch: its name and logo in the institute switcher and the branch views.
     */
    public void stagedMemberOfInstituteOrParent(String route, CustomUserDetails user, String instituteId) {
        validator.guardRecord(route, user, () -> selfOrParentOfSubOrg(instituteId),
                validator::requireInstituteMemberOrSuperAdmin, null);
    }

    /**
     * {@code instituteId}, or - when it is a sub-organization linked under the institute the
     * request is made in ({@code clientId}) - that parent institute.
     */
    private List<String> selfOrParentOfSubOrg(String instituteId) {
        String own = validator.clientInstituteId();
        if (!StringUtils.hasText(instituteId) || !StringUtils.hasText(own) || own.equals(instituteId)) {
            return named(instituteId);
        }
        List<String> parents = records.ofSubOrg(instituteId);
        return parents != null && parents.contains(own) ? List.of(own) : named(instituteId);
    }

    /** Staged: staff of {@code instituteId}, or a member of it holding the PARENT role. */
    public void stagedStaffOrParentOfInstitute(String route, CustomUserDetails user, String instituteId) {
        validator.guardRecord(route, user, () -> named(instituteId), (caller, institute) -> {
            if (hasAuthority(caller, "PARENT")) {
                validator.requireInstituteMemberOrSuperAdmin(caller, institute);
            } else {
                validator.requireInstituteStaffOrSuperAdmin(caller, institute);
            }
        }, null);
    }

    /**
     * Staged: the caller is {@code ownerUserId} (decided from the token alone, so it holds with
     * no {@code clientId}), or staff of the institute the request names.
     */
    public void stagedSelfOrStaffOfInstitute(String route, CustomUserDetails user, String ownerUserId,
                                             String instituteId) {
        if (isSelf(user, ownerUserId)) {
            return;
        }
        stagedStaffOf(route, user, () -> named(instituteId), null);
    }

    /**
     * Staged: the caller is the plan's owner, or staff of the plan's institute. Both are taken
     * from the plan the handler has already loaded; the institute is looked up only for a
     * caller who is not the owner and a plan that does not carry it.
     */
    public void stagedPlanOwnerOrStaff(String route, CustomUserDetails user, String userPlanId,
                                       String ownerUserId, String planInstituteId) {
        if (isSelf(user, ownerUserId)) {
            return;
        }
        stagedStaffOf(route, user, () -> StringUtils.hasText(planInstituteId)
                ? List.of(planInstituteId) : records.ofUserPlan(userPlanId), null);
    }

    /**
     * Staged: the caller is {@code learnerUserId}, a guardian linked to that learner, or staff
     * of an institute the batch belongs to (of the {@code clientId} institute when no batch is
     * named). The guardian link is verified only when enforcement is on for the
     * {@code clientId} institute; otherwise such a call is logged with
     * {@code reason=guardian_link_not_checked}.
     */
    public void stagedSelfOrStaffOfBatch(String route, CustomUserDetails user, String learnerUserId,
                                         String packageSessionId) {
        if (isSelf(user, learnerUserId)) {
            return;
        }
        if (hasAuthority(user, "PARENT") && !validator.isStaffPrincipal(user)) {
            String institute = validator.clientInstituteId();
            if (validator.isEnforcedFor(institute)) {
                guardianAccessGuard.requireLinkedChild(user, learnerUserId);
            } else {
                validator.logIfWouldRefuse(route, user, institute, "guardian_link_not_checked", false);
            }
            return;
        }
        Supplier<List<String>> institutes = StringUtils.hasText(packageSessionId)
                ? batches(List.of(packageSessionId), null)
                : () -> named(validator.clientInstituteId());
        validator.guardRecord(route, user, institutes, (caller, institute) -> {
            try {
                validator.requireInstituteStaffOrSuperAdmin(caller, institute);
            } catch (RuntimeException e) {
                throw new ForbiddenException("Access denied: only the learner's own record or institute staff");
            }
        }, null);
    }

    /**
     * Staged: an ACTIVE admin of the sub-organization (decided from enrolment data, so it holds
     * with no {@code clientId}), or staff of the sub-organization's parent institute.
     *
     * @param subOrgId         the sub-organization, or null when the route names only a batch
     * @param packageSessionId narrows the admin test to this batch when given
     * @param adminInstituteId narrows the admin test to enrolments under this institute when given
     * @param parentInstitutes resolves the parent institute(s); alternatives of one record
     */
    public void stagedSubOrgAdminOrStaff(String route, CustomUserDetails user, String subOrgId,
                                         String packageSessionId, String adminInstituteId,
                                         Supplier<? extends Collection<String>> parentInstitutes,
                                         Runnable previousCheck) {
        Boolean[] admin = {null};
        Supplier<Boolean> isAdmin = () -> {
            if (admin[0] == null) {
                admin[0] = user != null && records.isActiveSubOrgAdmin(user.getUserId(), subOrgId,
                        packageSessionId, adminInstituteId);
            }
            return admin[0];
        };
        if (!validator.isStaffPrincipal(user) && quietly(isAdmin)) {
            // Allowed by the new rule; the earlier check keeps deciding only while staged.
            if (previousCheck != null && !validator.isInstituteGuardsEnforced()) {
                previousCheck.run();
            }
            return;
        }
        validator.guardRecord(route, user, anyOf(parentInstitutes), (caller, institute) -> {
            try {
                validator.requireInstituteStaffOrSuperAdmin(caller, institute);
            } catch (RuntimeException e) {
                if (!isAdmin.get()) {
                    throw new ForbiddenException(
                            "Access denied: sub-organization admin or staff of the institute required");
                }
            }
        }, previousCheck);
    }

    /** {@link #stagedSubOrgAdminOrStaff} with the parent resolved from the sub-organization link. */
    public void stagedSubOrgAdminOrStaff(String route, CustomUserDetails user, String subOrgId,
                                         String packageSessionId) {
        stagedSubOrgAdminOrStaff(route, user, subOrgId, packageSessionId, null, () -> records.ofSubOrg(subOrgId),
                null);
    }

    /** Staged: an ACTIVE sub-organization admin in this batch, or staff of an institute the batch belongs to. */
    public void stagedSubOrgAdminOrStaffOfBatch(String route, CustomUserDetails user, String packageSessionId) {
        stagedSubOrgAdminOrStaff(route, user, null, packageSessionId, null,
                batches(packageSessionId == null ? null : List.of(packageSessionId), null), null);
    }

    /**
     * Staged: the caller is {@code memberUserId}, an ACTIVE admin of a sub-organization that
     * member belongs to, or institute staff.
     */
    public void stagedSelfOrSubOrgAdminOrStaff(String route, CustomUserDetails user, String memberUserId) {
        if (isSelf(user, memberUserId) || validator.isStaffPrincipal(user)) {
            return;
        }
        String own = validator.clientInstituteId();
        validator.guardRecord(route, user, () -> named(StringUtils.hasText(own) ? own : "-"),
                (caller, institute) -> {
                    if (caller == null || !records.isSubOrgAdminOfMember(caller.getUserId(), memberUserId)) {
                        throw new ForbiddenException(
                                "Access denied: only the member's own record, a sub-organization admin or staff");
                    }
                }, null);
    }

    /** Staged: a platform super admin on the allowlist. */
    public void stagedSuperAdmin(String route, CustomUserDetails user) {
        validator.logIfWouldRefuse(route, user, validator.clientInstituteId(), "not_super_admin",
                validator.isPlatformSuperAdmin(user));
        if (validator.isInstituteGuardsEnforced() && !validator.isPlatformSuperAdmin(user)) {
            throw new ForbiddenException("Access denied: platform super admin required");
        }
    }

    /**
     * Staged, for a listing of one learner's plans that names no institute: only the plans of
     * the caller's {@code clientId} institute are returned. A plan of another institute is
     * dropped when enforcement is on for that institute; otherwise the listing is returned
     * unchanged and one {@code INSTITUTE_GUARD_WOULD_REFUSE} line is logged. One lookup.
     */
    public <T> List<T> stagedPlansOfOwnInstitute(String route, CustomUserDetails user, List<T> plans,
                                                 java.util.function.Function<T, String> userPlanId) {
        if (plans == null || plans.isEmpty() || validator.isPlatformSuperAdmin(user)) {
            return plans;
        }
        java.util.Map<String, String> instituteByPlan;
        try {
            List<String> ids = new ArrayList<>();
            for (T plan : plans) {
                ids.add(userPlanId.apply(plan));
            }
            instituteByPlan = records.institutesByUserPlan(ids);
        } catch (RuntimeException e) {
            if (validator.isInstituteGuardsEnforced()) {
                throw new ForbiddenException("Access denied: the institute of this record could not be resolved");
            }
            validator.logIfWouldRefuse(route, user, null, "institute_unresolved", false);
            return plans;
        }
        String own = validator.clientInstituteId();
        List<T> kept = new ArrayList<>(plans.size());
        String loggedInstitute = null;
        boolean unresolved = false;
        for (T plan : plans) {
            String institute = instituteByPlan.get(userPlanId.apply(plan));
            if (institute == null) {
                unresolved = true;
                if (!validator.isInstituteGuardsEnforced()) {
                    kept.add(plan);
                }
                continue;
            }
            if (institute.equals(own)) {
                kept.add(plan);
            } else if (!validator.isEnforcedFor(institute)) {
                kept.add(plan);
                loggedInstitute = institute;
            }
        }
        if (loggedInstitute != null) {
            validator.logIfWouldRefuse(route, user, loggedInstitute, "other_institute", false);
        } else if (unresolved && !validator.isInstituteGuardsEnforced()) {
            validator.logIfWouldRefuse(route, user, null, "institute_unresolved", false);
        }
        return kept.size() == plans.size() ? plans : kept;
    }

    /** Staged check with a route's own rule; see {@link InstituteAccessValidator#guardRecord}. */
    public void staged(String route, CustomUserDetails user, Supplier<? extends Collection<String>> recordInstitutes,
                       BiConsumer<CustomUserDetails, String> check, Runnable previousCheck) {
        validator.guardRecord(route, user, recordInstitutes, check, previousCheck);
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The institutes to check for a set of batches. A batch may belong to several institutes;
     * the caller's {@code clientId} institute is used when every batch belongs to it. Otherwise
     * one institute of the first batch that does not: one enforcement is on for, if any.
     */
    private Supplier<List<String>> batches(Collection<String> packageSessionIds, String fallbackInstituteId) {
        return () -> {
            List<Set<String>> perBatch = records.ofEachPackageSession(packageSessionIds);
            if (perBatch.isEmpty()) {
                return named(fallbackInstituteId);
            }
            String own = validator.clientInstituteId();
            for (Set<String> institutes : perBatch) {
                if (own == null || !institutes.contains(own)) {
                    return List.of(representative(institutes));
                }
            }
            return List.of(own);
        };
    }

    /** Alternatives of one record: the caller's {@code clientId} institute when it is one of them. */
    private Supplier<List<String>> anyOf(Supplier<? extends Collection<String>> alternatives) {
        return () -> {
            Collection<String> found = alternatives.get();
            if (found == null || found.isEmpty()) {
                return List.of();
            }
            String own = validator.clientInstituteId();
            if (own != null && found.contains(own)) {
                return List.of(own);
            }
            return List.of(representative(found));
        };
    }

    /** One of the institutes a record belongs to: one enforcement is on for, else the first. */
    private String representative(Collection<String> institutes) {
        for (String institute : institutes) {
            if (validator.isEnforcedFor(institute)) {
                return institute;
            }
        }
        return institutes.iterator().next();
    }

    private static List<String> named(String instituteId) {
        return StringUtils.hasText(instituteId) ? List.of(instituteId) : List.of();
    }

    private static boolean isSelf(CustomUserDetails user, String userId) {
        return user != null && StringUtils.hasText(userId) && userId.equals(user.getUserId());
    }

    private static boolean hasAuthority(CustomUserDetails user, String name) {
        return user != null && user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(a -> a != null && name.equalsIgnoreCase(a.getAuthority()));
    }

    /** A lookup whose failure counts as "no" while enforcement is off. */
    private boolean quietly(Supplier<Boolean> lookup) {
        try {
            return Boolean.TRUE.equals(lookup.get());
        } catch (RuntimeException e) {
            if (validator.isInstituteGuardsEnforced()) {
                throw e;
            }
            return false;
        }
    }
}
