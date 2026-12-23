package vacademy.io.admin_core_service.core.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shared utility to validate that an authenticated user belongs to
 * the institute they are trying to access. Prevents cross-tenant data access.
 *
 * Usage in controllers:
 * <pre>
 *   &#64;Autowired
 *   private InstituteAccessValidator instituteAccessValidator;
 *
 *   // In any endpoint method:
 *   instituteAccessValidator.validateUserAccess(user, instituteId);
 * </pre>
 */
@Component
public class InstituteAccessValidator {

    private static final Logger log = LoggerFactory.getLogger(InstituteAccessValidator.class);

    /**
     * security.institute-guards.enforce (env SECURITY_INSTITUTE_GUARDS_ENFORCE), default true.
     * Off: the routes that use {@link #guardStaff}, {@link #guardAdmin}, {@link #guardMember} or
     * {@link #guard} evaluate the "...OrSuperAdmin" check, log
     * {@code INSTITUTE_GUARD_WOULD_REFUSE} when it would refuse, and then apply the previous
     * check unchanged. On: the "...OrSuperAdmin" check decides.
     */
    @Value("${security.institute-guards.enforce:true}")
    private boolean instituteGuardsEnforced = true;

    public boolean isInstituteGuardsEnforced() {
        return instituteGuardsEnforced;
    }

    /**
     * Staff of the institute or an allowlisted super admin ({@link #requireInstituteStaffOrSuperAdmin});
     * the previous check is {@link #validateUserAccess}.
     */
    public void guardStaff(String route, CustomUserDetails user, String instituteId) {
        guard(route, user, () -> instituteId, this::requireInstituteStaffOrSuperAdmin,
                () -> validateUserAccess(user, instituteId));
    }

    /**
     * ADMIN of the institute or an allowlisted super admin ({@link #requireInstituteAdminOrSuperAdmin});
     * the previous check is {@link #requireAdminAccess}.
     */
    public void guardAdmin(String route, CustomUserDetails user, String instituteId) {
        guard(route, user, () -> instituteId, this::requireInstituteAdminOrSuperAdmin,
                () -> requireAdminAccess(user, instituteId));
    }

    /**
     * Member of the institute or an allowlisted super admin ({@link #requireInstituteMemberOrSuperAdmin});
     * the previous check is {@link #validateUserAccess}.
     */
    public void guardMember(String route, CustomUserDetails user, String instituteId) {
        guard(route, user, () -> instituteId, this::requireInstituteMemberOrSuperAdmin,
                () -> validateUserAccess(user, instituteId));
    }

    /**
     * Runs {@code check} against the institute from {@code instituteId} when enforcement is on.
     * When it is off, {@code check} (and the institute lookup) only decide whether to log
     * {@code INSTITUTE_GUARD_WOULD_REFUSE}; any error from them is swallowed and
     * {@code previousCheck} then runs exactly as before.
     */
    public void guard(String route, CustomUserDetails user, Supplier<String> instituteId,
                      BiConsumer<CustomUserDetails, String> check, Runnable previousCheck) {
        if (instituteGuardsEnforced) {
            check.accept(user, instituteId.get());
            return;
        }
        String institute = null;
        String reason = null;
        try {
            institute = instituteId.get();
            check.accept(user, institute);
        } catch (RuntimeException e) {
            reason = refusalReason(e);
        }
        if (reason == null) {
            previousCheck.run();
            return;
        }
        try {
            previousCheck.run();
        } catch (RuntimeException e) {
            logWouldRefuse(route, user, institute, reason, "refuse");
            throw e;
        }
        logWouldRefuse(route, user, institute, reason, "allow");
    }

    /**
     * security.institute-guards.enforce-institutes (env SECURITY_INSTITUTE_GUARDS_ENFORCE_INSTITUTES),
     * comma separated institute ids, default empty. The record checks ({@link #guardRecord},
     * {@link #guardStaffOfRecord} and the staff principal check's staged part) decide for a
     * listed institute even while {@code security.institute-guards.enforce} is off.
     */
    @Value("${security.institute-guards.enforce-institutes:}")
    private String enforcedInstitutesRaw;

    private volatile Set<String> enforcedInstitutes;

    private Set<String> enforcedInstitutes() {
        Set<String> parsed = enforcedInstitutes;
        if (parsed == null) {
            parsed = new HashSet<>();
            if (enforcedInstitutesRaw != null) {
                for (String id : enforcedInstitutesRaw.split(",")) {
                    if (!id.isBlank()) {
                        parsed.add(id.trim());
                    }
                }
            }
            enforcedInstitutes = parsed;
        }
        return parsed;
    }

    /** True when the record checks decide for {@code instituteId}: the global flag, or the institute is listed. */
    public boolean isEnforcedFor(String instituteId) {
        return instituteGuardsEnforced || (instituteId != null && enforcedInstitutes().contains(instituteId));
    }

    /**
     * security.institute-guards.staff-principal.enforce (env
     * SECURITY_INSTITUTE_GUARDS_STAFF_PRINCIPAL_ENFORCE), default true. False: {@link #requireStaffPrincipal}
     * only logs {@code INSTITUTE_GUARD_WOULD_REFUSE}, unless enforcement is on (see {@link #isEnforcedFor}).
     */
    @Value("${security.institute-guards.staff-principal.enforce:true}")
    private boolean staffPrincipalEnforced = true;

    /**
     * The caller must be institute staff: ADMIN, TEACHER, EVALUATOR, MENTOR, COUNSELLOR or a
     * custom institute role; learner roles (STUDENT / PARENT / GUARDIAN) and commerce roles are
     * not staff roles. A platform super admin on the allowlist passes.
     *
     * <p>Decided from the principal's authorities; when the request carries none, from the role
     * names in the caller's signed token. No lookup. The institute a request names is not
     * compared with the header here - that is the record check ({@link #guardRecord}).
     * A caller that cannot be classified from that data is handled as a staged case: logged as
     * {@code INSTITUTE_GUARD_WOULD_REFUSE} and decided by {@link #isEnforcedFor}. A learner role
     * next to other names is decided by the caller's ACTIVE roles at the institute
     * ({@link #learnerRoleOverriddenByAssignedRole}, one cached lookup).
     *
     * <p>Staged reasons: {@code learner_with_other_authority}, {@code commerce_only},
     * {@code no_institute_context} (no {@code clientId}), {@code no_role_in_institute}
     * ({@code clientId} names an institute the caller holds no role in) and
     * {@code token_roles_unreadable}.
     */
    public void requireStaffPrincipal(String route, CustomUserDetails user) {
        if (user != null && isPlatformSuperAdmin(user)) {
            return;
        }
        // "Staged" outcomes are decided by the enforcement flags; "refused" ones also by the switch above.
        String refused = null;
        String staged = null;
        if (user == null) {
            refused = "no_user";
        } else {
            Set<String> authorities = authorityNames(user);
            if (authorities.isEmpty()) {
                Set<String> tokenRoles = null;
                try {
                    tokenRoles = signedTokenRoleNames();
                } catch (RuntimeException e) {
                    // Not readable.
                }
                if (tokenRoles == null) {
                    staged = "token_roles_unreadable";
                } else {
                    Set<String> roles = upperCased(tokenRoles);
                    boolean commerce = roles.stream().anyMatch(COMMERCE_ROLE_NAMES::contains);
                    roles.removeAll(COMMERCE_ROLE_NAMES);
                    roles.removeAll(LEARNER_ROLE_NAMES);
                    if (!roles.isEmpty()) {
                        // No authorities: either the request names no institute (no clientId), or
                        // the caller holds no role in the one it names.
                        String header = currentClientIdHeader();
                        staged = header == null || header.isBlank() ? "no_institute_context" : "no_role_in_institute";
                    } else if (commerce) {
                        staged = "commerce_only";
                    } else {
                        refused = "no_staff_role_in_token";
                    }
                }
            } else {
                boolean learner = authorities.stream().anyMatch(LEARNER_ROLE_NAMES::contains);
                boolean overridden = authorities.stream().anyMatch(LEARNER_OVERRIDING_ROLE_NAMES::contains);
                boolean commerce = authorities.stream().anyMatch(COMMERCE_ROLE_NAMES::contains);
                authorities.removeAll(COMMERCE_ROLE_NAMES);
                authorities.removeAll(LEARNER_ROLE_NAMES);
                if (authorities.isEmpty()) {
                    if (commerce) {
                        staged = "commerce_only";
                    } else {
                        refused = "learner_only";
                    }
                } else if (learner && !overridden && !learnerRoleOverriddenByAssignedRole(user)) {
                    staged = "learner_with_other_authority";
                } else {
                    return;
                }
            }
        }
        String institute = currentClientIdHeader();
        if ((refused != null && staffPrincipalEnforced) || isEnforcedFor(institute)) {
            throw new ForbiddenException("Access denied: staff role required");
        }
        logWouldRefuse(route, user, institute, refused != null ? refused : staged, "allow");
        markLogged(route);
    }

    /**
     * The role names the caller's signed token carries, over every institute. Empty when the
     * token carries none; null when they cannot be read (no request, no bearer token, no
     * {@code authorities} claim, or a claim of another shape).
     */
    protected Set<String> signedTokenRoleNames() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return null;
        }
        String header = servletAttributes.getRequest().getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        Object claim = JwtService.parseSignedClaims(header.substring(7)).get("authorities");
        if (!(claim instanceof java.util.Map<?, ?> byInstitute)) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (Object forInstitute : byInstitute.values()) {
            if (!(forInstitute instanceof java.util.Map<?, ?> entry)) {
                return null;
            }
            Object roles = entry.get("roles");
            if (roles == null) {
                continue;
            }
            if (!(roles instanceof Collection<?> list)) {
                return null;
            }
            for (Object role : list) {
                if (role != null && !role.toString().isBlank()) {
                    names.add(role.toString());
                }
            }
        }
        return names;
    }

    private static Set<String> upperCased(Set<String> names) {
        Set<String> out = new HashSet<>();
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                out.add(name.trim().toUpperCase());
            }
        }
        return out;
    }

    private static final String LOGGED_MARKER = "instituteGuard.staffCheckLogged.";

    /** Remembers, for this request, that the staff check already logged this route. */
    private static void markLogged(String route) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            attributes.setAttribute(LOGGED_MARKER + route, Boolean.TRUE, RequestAttributes.SCOPE_REQUEST);
        }
    }

    private static boolean alreadyLogged(String route) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes != null
                && attributes.getAttribute(LOGGED_MARKER + route, RequestAttributes.SCOPE_REQUEST) != null;
    }

    /** Non-throwing form of {@link #requireStaffPrincipal} without the log line. */
    public boolean isStaffPrincipal(CustomUserDetails user) {
        if (user == null) {
            return false;
        }
        if (isPlatformSuperAdmin(user)) {
            return true;
        }
        Set<String> authorities = authorityNames(user);
        authorities.removeAll(COMMERCE_ROLE_NAMES);
        authorities.removeAll(LEARNER_ROLE_NAMES);
        return !authorities.isEmpty();
    }

    /**
     * {@link #requireStaffPrincipal} now, plus the staged record check: staff of the institute
     * the record belongs to ({@link #requireInstituteStaffOrSuperAdmin}).
     *
     * @param recordInstitutes resolves the institute(s) of the record from the server's own
     *                         data; see {@link #guardRecord}
     */
    public void guardStaffOfRecord(String route, CustomUserDetails user,
                                   Supplier<? extends Collection<String>> recordInstitutes) {
        requireStaffPrincipal(route, user);
        guardRecord(route, user, recordInstitutes, this::requireInstituteStaffOrSuperAdmin, null);
    }

    /** {@link #guardStaffOfRecord} for a route that names the institute itself. */
    public void guardStaffOfInstitute(String route, CustomUserDetails user, String instituteId) {
        guardStaffOfRecord(route, user, () -> instituteId == null ? List.of() : List.of(instituteId));
    }

    /**
     * Staged check against the institute(s) a record belongs to.
     *
     * <p>Enforcement is on for an institute when {@code security.institute-guards.enforce} is
     * true or the institute is in {@code security.institute-guards.enforce-institutes}. For such
     * an institute {@code check} decides. For any other institute {@code check} only decides
     * whether {@code INSTITUTE_GUARD_WOULD_REFUSE} is logged, and {@code previousCheck} (may be
     * null) then runs exactly as before.
     *
     * <p>When the lookup fails or finds no institute: with the global flag on the request is
     * refused; otherwise {@code reason=institute_unresolved} is logged and nothing is refused.
     * While the global flag is off, no error of the lookup or of {@code check} for an
     * institute that is not listed reaches the caller.
     */
    public void guardRecord(String route, CustomUserDetails user,
                            Supplier<? extends Collection<String>> recordInstitutes,
                            BiConsumer<CustomUserDetails, String> check, Runnable previousCheck) {
        Set<String> institutes = new LinkedHashSet<>();
        try {
            Collection<String> resolved = recordInstitutes.get();
            if (resolved != null) {
                for (String id : resolved) {
                    if (id != null && !id.isBlank()) {
                        institutes.add(id);
                    }
                }
            }
        } catch (RuntimeException e) {
            institutes.clear();
            if (!instituteGuardsEnforced) {
                log.warn("INSTITUTE_GUARD_LOOKUP_FAILED route={} user={} error={}", route,
                        user != null ? logId(user.getUserId()) : null, e.getClass().getSimpleName());
            }
        }
        if (institutes.isEmpty()) {
            if (instituteGuardsEnforced) {
                if (isPlatformSuperAdmin(user)) {
                    return;
                }
                throw new ForbiddenException("Access denied: the institute of this record could not be resolved");
            }
            runPrevious(route, user, null, "institute_unresolved", previousCheck);
            return;
        }
        String stagedInstitute = null;
        String stagedReason = null;
        boolean enforcedForAll = true;
        for (String institute : institutes) {
            if (isEnforcedFor(institute)) {
                check.accept(user, institute);
                continue;
            }
            enforcedForAll = false;
            if (stagedReason != null) {
                continue;
            }
            try {
                check.accept(user, institute);
            } catch (RuntimeException e) {
                stagedInstitute = institute;
                stagedReason = refusalReason(e);
            }
        }
        if (enforcedForAll) {
            return;
        }
        if (stagedReason == null) {
            if (previousCheck != null) {
                previousCheck.run();
            }
            return;
        }
        runPrevious(route, user, stagedInstitute, stagedReason, previousCheck);
    }

    private void runPrevious(String route, CustomUserDetails user, String institute, String reason,
                             Runnable previousCheck) {
        // One line per route and request: the staff check's own line stands for the record check too.
        boolean logged = alreadyLogged(route);
        if (previousCheck != null) {
            try {
                previousCheck.run();
            } catch (RuntimeException e) {
                if (!logged) {
                    logWouldRefuse(route, user, institute, reason, "refuse");
                }
                throw e;
            }
        }
        if (!logged) {
            logWouldRefuse(route, user, institute, reason, "allow");
        }
    }

    /**
     * Logs {@code INSTITUTE_GUARD_WOULD_REFUSE} when {@code newRuleAllows} is false for a
     * decision that is made by another rule today. Never throws and changes nothing.
     */
    public void logIfWouldRefuse(String route, CustomUserDetails user, String instituteId, String reason,
                                 boolean newRuleAllows) {
        if (!newRuleAllows) {
            try {
                if (alreadyLogged(route)) {
                    return;
                }
                logWouldRefuse(route, user, instituteId, reason, "allow");
            } catch (RuntimeException ignored) {
                // logging only
            }
        }
    }

    /**
     * For a decision the root flag makes today. Logs {@code INSTITUTE_GUARD_WOULD_REFUSE} with
     * {@code reason=root_flag_only} when the caller carries the root flag and
     * {@code authorityRuleAllows} is false, i.e. a rule based on the caller's authorities
     * would not have allowed it. At most one line per route and request. Never throws and
     * changes nothing.
     */
    public static void logRootFlagOnly(String route, CustomUserDetails user, boolean authorityRuleAllows) {
        logRootFlagOnly(route, user, authorityRuleAllows, "root_flag_only");
    }

    /** {@link #logRootFlagOnly(String, CustomUserDetails, boolean)} with another reason. */
    public static void logRootFlagOnly(String route, CustomUserDetails user, boolean authorityRuleAllows, String reason) {
        if (user != null && user.isRootUser() && !authorityRuleAllows) {
            logWouldDiffer(route, user, reason, "allow");
        }
    }

    /**
     * Logs the {@code INSTITUTE_GUARD_WOULD_REFUSE} line for a decision that stays as it is;
     * {@code previousOutcome} is what the request gets today. At most one line per route and
     * request. Never throws.
     */
    public static void logWouldDiffer(String route, CustomUserDetails user, String reason, String previousOutcome) {
        try {
            String institute = null;
            RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
            if (attributes != null) {
                String marker = "instituteGuard.logged." + route;
                if (attributes.getAttribute(marker, RequestAttributes.SCOPE_REQUEST) != null) {
                    return;
                }
                attributes.setAttribute(marker, Boolean.TRUE, RequestAttributes.SCOPE_REQUEST);
                if (attributes instanceof ServletRequestAttributes servletAttributes) {
                    institute = servletAttributes.getRequest().getHeader("clientId");
                }
            }
            log.warn("INSTITUTE_GUARD_WOULD_REFUSE route={} user={} institute={} reason={} previous={}",
                    route, user != null ? logId(user.getUserId()) : null, logId(institute), reason, previousOutcome);
        } catch (RuntimeException ignored) {
            // logging only
        }
    }

    /** True when the caller holds one of {@code names} among its authorities (case-insensitive). */
    public static boolean hasAnyAuthority(CustomUserDetails user, String... names) {
        if (user == null || user.getAuthorities() == null) {
            return false;
        }
        for (GrantedAuthority authority : user.getAuthorities()) {
            if (authority == null || authority.getAuthority() == null) {
                continue;
            }
            for (String name : names) {
                if (name.equalsIgnoreCase(authority.getAuthority().trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * True when the caller holds the ADMIN authority and it was minted for {@code instituteId}
     * (the {@code clientId} header names it). Reads the principal and the header only.
     */
    public static boolean isAdminPrincipalOf(CustomUserDetails user, String instituteId) {
        if (!hasAnyAuthority(user, "ADMIN") || instituteId == null) {
            return false;
        }
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servletAttributes
                && instituteId.equals(servletAttributes.getRequest().getHeader("clientId"));
    }

    private static Set<String> authorityNames(CustomUserDetails user) {
        Set<String> authorities = new HashSet<>();
        if (user.getAuthorities() != null) {
            for (GrantedAuthority authority : user.getAuthorities()) {
                if (authority != null && authority.getAuthority() != null && !authority.getAuthority().isBlank()) {
                    authorities.add(authority.getAuthority().trim().toUpperCase());
                }
            }
        }
        return authorities;
    }

    /** Logs a refusal the enforced check would have made; ids only. */
    public void logWouldRefuse(String route, CustomUserDetails user, String instituteId, String reason,
                               String previousOutcome) {
        log.warn("INSTITUTE_GUARD_WOULD_REFUSE route={} user={} institute={} reason={} previous={}",
                route, user != null ? logId(user.getUserId()) : null, logId(instituteId), reason, previousOutcome);
    }

    private static final java.util.regex.Pattern LOG_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /**
     * An id as it is written to the {@code INSTITUTE_GUARD_*} lines: letters, digits, {@code _}
     * and {@code -}, at most 64 characters. Anything else is written as {@code invalid}; a
     * missing id as {@code null}.
     */
    static String logId(String id) {
        if (id == null) {
            return null;
        }
        return LOG_ID.matcher(id).matches() ? id : "invalid";
    }

    private static String refusalReason(RuntimeException e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.contains("authentication required")) return "no_user";
        if (message.contains("Institute ID is required")) return "no_institute";
        if (message.contains("admin role required")) return "not_admin";
        if (message.contains("staff role required")) return "not_staff";
        if (message.contains("does not belong")) return "not_member";
        if (message.contains("not found")) return "not_found";
        if (message.contains("could not be resolved")) return "institute_unresolved";
        if (message.contains("own record")) return "not_self";
        if (message.contains("sub-organization admin")) return "not_suborg_admin";
        if (message.contains("super admin")) return "not_super_admin";
        if (message.contains("another institute")) return "other_institute";
        return e.getClass().getSimpleName();
    }

    /**
     * Validates that the given user has an active or invited role in the specified institute.
     * The User entity's roles set is filtered by {@code @Where(clause = "status IN ('ACTIVE', 'INVITED')")}
     * at the JPA level, so only valid roles are checked.
     *
     * @param user        The authenticated user (from @RequestAttribute)
     * @param instituteId The institute ID being accessed
     * @throws VacademyException if the user does not belong to the institute
     */
    public void validateUserAccess(CustomUserDetails user, String instituteId) {
        if (user == null) {
            throw new VacademyException("User authentication required");
        }
        if (instituteId == null || instituteId.isBlank()) {
            throw new VacademyException("Institute ID is required");
        }

        // Platform super admins (allowlist) act on behalf of any institute, with or without a
        // clientId header.
        if (isPlatformSuperAdmin(user)) {
            return;
        }
        // The root flag is carried by learners and staff alike, so it does not prove
        // membership. See rootFlagStillAllows.
        if (user.isRootUser()) {
            try {
                requireMemberWithoutRootBypass(user, instituteId);
                return;
            } catch (RuntimeException e) {
                if (rootFlagStillAllows(user, instituteId, "root_flag_membership")) {
                    return;
                }
                throw new VacademyException("Access denied: user does not belong to institute " + instituteId);
            }
        }

        Set<UserRole> roles = user.getRoles();
        if (roles != null && !roles.isEmpty()) {
            boolean hasAccess = roles.stream()
                    .anyMatch(role -> instituteId.equals(role.getInstituteId()));
            if (!hasAccess) {
                throw new VacademyException("Access denied: user does not belong to institute " + instituteId);
            }
            return;
        }

        // In this service the principal is rebuilt from auth_service's HTTP
        // payload (UserServiceDTO), which never carries the JPA roles set — so
        // for every non-root caller `roles` is null here. The institute-scoped
        // fact we do have is the authorities list: auth_service mints it by
        // filtering the user's roles to the clientId-header institute, so a
        // non-empty authorities list proves membership in exactly that
        // institute. Spoofing clientId to another institute yields an empty
        // authorities list, and a clientId/instituteId mismatch is rejected
        // below — cross-tenant access stays blocked.
        if (user.getAuthorities() == null || user.getAuthorities().isEmpty()) {
            throw new VacademyException("Access denied: user has no institute associations");
        }

        String clientInstituteId = currentClientIdHeader();
        if (!instituteId.equals(clientInstituteId)) {
            throw new VacademyException("Access denied: user does not belong to institute " + instituteId);
        }
    }

    /**
     * Validates institute membership (see {@link #validateUserAccess}) AND that the caller's
     * role in that institute is specifically ADMIN -- for endpoints that must be restricted to
     * institute admins (e.g. building/managing onboarding flows, completing a step as-admin),
     * not just any institute member (a student or teacher also "belongs" to the institute per
     * {@code validateUserAccess} alone). The root flag passes both checks only while
     * {@code security.root-flag.enforce} is off, same as {@link #validateUserAccess}.
     */
    public void requireAdminAccess(CustomUserDetails user, String instituteId) {
        validateUserAccess(user, instituteId);
        if (!isInstituteAdmin(user)) {
            throw new ForbiddenException("Access denied: institute admin role required");
        }
    }

    /**
     * Institute ADMIN only, with NO root-user bypass -- for endpoints that mint credentials
     * or spend credits on the institute's behalf (e.g. AI-calling API keys). The root flag
     * is not consulted here.
     *
     * <p>Membership is the non-root test of {@code validateUserAccess} (a non-empty
     * authorities list with the clientId header equal to {@code instituteId}); on top of
     * that the caller must hold the ADMIN role there (a STUDENT or TEACHER is refused). A
     * real institute admin always passes: the dashboard sends the clientId header and
     * auth_service puts the ADMIN role name into the authorities for that institute.
     */
    public void requireInstituteAdmin(CustomUserDetails user, String instituteId) {
        requireMemberWithoutRootBypass(user, instituteId);
        if (!hasAdminAuthority(user)) {
            throw new ForbiddenException("Access denied: institute admin role required");
        }
    }

    /**
     * Institute STAFF only, with NO root-user bypass -- for endpoints that spend the
     * institute's credits but that any staff member may use, not just admins (placing AI
     * calls from the leads UI, bulk AI campaigns, the AI call queue). Same staff test as
     * {@link #requireStaffAccess}; membership as in {@link #requireInstituteAdmin}.
     */
    public void requireInstituteStaff(CustomUserDetails user, String instituteId) {
        requireMemberWithoutRootBypass(user, instituteId);
        requireStaffAuthorities(user);
    }

    /**
     * Any member of the institute (learner or staff), with NO root-user bypass: a non-empty
     * authorities list and the clientId header equal to {@code instituteId}. For learner-facing
     * endpoints that act on the caller's own data in that institute (the learner home).
     */
    public void requireInstituteMember(CustomUserDetails user, String instituteId) {
        requireMemberWithoutRootBypass(user, instituteId);
    }

    /**
     * {@link #requireInstituteAdmin}, or a platform super admin on the SUPER_ADMIN_USER_IDS
     * allowlist (see {@link #isPlatformSuperAdmin}) so Vacademy operations keep access to every
     * institute. The root flag is not consulted.
     */
    public void requireInstituteAdminOrSuperAdmin(CustomUserDetails user, String instituteId) {
        requireInstituteId(instituteId);
        if (isPlatformSuperAdmin(user)) {
            return;
        }
        requireInstituteAdmin(user, instituteId);
    }

    private static final List<String> ROLES_GIVEN_BY_ADMINS =
            List.of("ADMIN", HrAccessGuard.ROLE_HR_ADMIN, HrAccessGuard.ROLE_HR_MANAGER);

    /** Which of ADMIN, HR_ADMIN and HR_MANAGER are among these names, in any case, with or without padding. */
    public static List<String> rolesGivenByAdmins(Collection<String> roleNames) {
        return roleNames == null ? List.of() : ROLES_GIVEN_BY_ADMINS.stream()
                .filter(name -> roleNames.stream().anyMatch(role -> role != null && name.equalsIgnoreCase(role.trim())))
                .toList();
    }

    private String facultyRoleNamesMode = "log";

    /**
     * security.faculty-role-names.mode (env SECURITY_FACULTY_ROLE_NAMES_MODE): off, log (default) or
     * enforce; any other value is log.
     */
    @Value("${security.faculty-role-names.mode:log}")
    void setFacultyRoleNamesMode(String mode) {
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        facultyRoleNamesMode = "off".equals(value) || "enforce".equals(value) ? value : "log";
        log.info("security.faculty-role-names.mode={}", facultyRoleNamesMode);
    }

    /**
     * The roles a request gives to people it asks to create in the institute: ADMIN, HR_ADMIN and
     * HR_MANAGER need a caller who passes {@link #requireInstituteAdminOrSuperAdmin}. For any other
     * caller {@code FACULTY_ROLE_WOULD_REFUSE} is written, with the route of the request; enforce
     * then refuses the request, log lets it go on. No lookup. Called once per request, before
     * anything is stored or sent; for the names of a list of people see {@link #rolesOf}.
     */
    public void guardRolesOfNewPeople(CustomUserDetails user, String instituteId, Collection<String> roleNames) {
        if ("off".equals(facultyRoleNamesMode)) {
            return;
        }
        List<String> asked = rolesGivenByAdmins(roleNames);
        if (asked.isEmpty()) {
            return;
        }
        try {
            requireInstituteAdminOrSuperAdmin(user, instituteId);
        } catch (RuntimeException refusal) {
            log.warn("FACULTY_ROLE_WOULD_REFUSE route={} user={} institute={} role={} mode={}", currentRoute(),
                    user != null ? logId(user.getUserId()) : null, logId(instituteId),
                    String.join(",", asked), facultyRoleNamesMode);
            if ("enforce".equals(facultyRoleNamesMode)) {
                throw refusal;
            }
        }
    }

    /**
     * Every role name the people of a request carry, for {@link #guardRolesOfNewPeople}. A missing
     * list, person or list of names adds none.
     */
    public static <P> List<String> rolesOf(Collection<P> people, Function<P, ? extends Collection<String>> roles) {
        return people == null ? List.of() : people.stream().filter(Objects::nonNull).map(roles)
                .filter(Objects::nonNull).<String>flatMap(Collection::stream).filter(Objects::nonNull).toList();
    }

    /**
     * People a request asks to create in the institute: only someone who works there may, whatever
     * the role names ({@link #requireInstituteStaffOrSuperAdmin}, in every mode); then
     * {@link #guardRolesOfNewPeople} for the names. A learner whose TEACHER role comes from signing
     * up in an institute where learners create courses is not staff here, and adds nobody.
     * {@code NEW_PEOPLE_REFUSED} is written for each refusal. Nothing happens for a request that
     * creates nobody. Called once per request, before anything is stored or sent.
     */
    public void guardNewPeople(CustomUserDetails user, String instituteId, Collection<UserDTO> people) {
        List<UserDTO> created = people == null ? List.of() : people.stream().filter(Objects::nonNull).toList();
        if (created.isEmpty()) {
            return;
        }
        try {
            requireInstituteStaffOrSuperAdmin(user, instituteId);
        } catch (RuntimeException refusal) {
            log.warn("NEW_PEOPLE_REFUSED route={} user={} institute={} people={}", currentRoute(),
                    user != null ? logId(user.getUserId()) : null, logId(instituteId), created.size());
            throw refusal;
        }
        guardRolesOfNewPeople(user, instituteId, rolesOf(created, UserDTO::getRoles));
    }

    /** {@link #requireInstituteStaff}, or a platform super admin on the allowlist. */
    public void requireInstituteStaffOrSuperAdmin(CustomUserDetails user, String instituteId) {
        requireInstituteId(instituteId);
        if (isPlatformSuperAdmin(user)) {
            return;
        }
        requireInstituteStaff(user, instituteId);
    }

    /** {@link #requireInstituteMember}, or a platform super admin on the allowlist. */
    public void requireInstituteMemberOrSuperAdmin(CustomUserDetails user, String instituteId) {
        requireInstituteId(instituteId);
        if (isPlatformSuperAdmin(user)) {
            return;
        }
        requireInstituteMember(user, instituteId);
    }

    /**
     * True when the caller's auth user id is on the SUPER_ADMIN_USER_IDS allowlist and, when the
     * token carried a signed user claim, that claim names the same id (the full
     * {@link SuperAdminAuthUtil#requireSuperAdmin} test). False when the list is unset. This is
     * an explicit allowlist, never the root flag.
     */
    public boolean isPlatformSuperAdmin(CustomUserDetails user) {
        if (user == null || !SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())) {
            return false;
        }
        try {
            SuperAdminAuthUtil.requireSuperAdmin(user);
            return true;
        } catch (VacademyException e) {
            return false;
        }
    }

    private static void requireInstituteId(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) {
            throw new VacademyException("Institute ID is required");
        }
    }

    /**
     * The non-root membership test of {@link #validateUserAccess}, without its root bypass.
     * Only the authorities path is used: in this service the principal is rebuilt from
     * auth_service's payload and its JPA roles set is always null, and the authorities are
     * minted for the clientId-header institute only, so they prove membership of exactly that one.
     */
    private void requireMemberWithoutRootBypass(CustomUserDetails user, String instituteId) {
        if (user == null) {
            throw new VacademyException("User authentication required");
        }
        if (instituteId == null || instituteId.isBlank()) {
            throw new VacademyException("Institute ID is required");
        }
        if (user.getAuthorities() == null || user.getAuthorities().isEmpty()
                || !instituteId.equals(currentClientIdHeader())) {
            throw new ForbiddenException("Access denied: user does not belong to institute " + instituteId);
        }
    }

    /** Authority names that identify institute staff. */
    private static final Set<String> STAFF_ROLE_NAMES = Set.of("ADMIN", "TEACHER", "EVALUATOR", "MENTOR");

    /** Authority names that identify a learner-side principal. */
    private static final Set<String> LEARNER_ROLE_NAMES = Set.of("STUDENT", "PARENT", "GUARDIAN");

    /**
     * Staff roles that outrank a learner role the same principal also holds. Only roles an
     * admin hands out belong here: TEACHER does not, because self-signup assigns
     * {@code [STUDENT, TEACHER]} to learners. COUNSELLOR is only ever assigned by an admin,
     * and some CRM institutes enrol their counsellors as STUDENT too.
     */
    private static final Set<String> LEARNER_OVERRIDING_ROLE_NAMES = Set.of("ADMIN", "COUNSELLOR");

    /**
     * Validates institute membership (see {@link #validateUserAccess}) AND that the caller is
     * institute STAFF -- for endpoints any staff member may use (award/revoke a learner badge,
     * read a learner's award list) but a learner or parent must not, even though they also
     * "belong" to the institute per {@code validateUserAccess} alone.
     *
     * <p>Why the ordered test instead of "has any authority": in this service the principal's
     * authorities list MIXES role names (ADMIN, TEACHER, STUDENT, ...) with permission names
     * (whatever the institute's role -> authority mapping grants). STUDENT and PARENT roles hold
     * zero permissions in prod today, so "non-empty authorities" happens to mean staff -- but that
     * is one admin click away from changing, and a learner carrying a stray permission name must
     * still be refused. A learner can ALSO carry TEACHER: auth_service's self-signup assigns
     * {@code [STUDENT, TEACHER]} to every learner when the institute enables
     * {@code allowLearnersToCreateCourses}, so "has TEACHER" alone does not prove staff either.
     * So, with A = the caller's authority names uppercased:
     * <ol>
     *   <li>platform super admin -> allow; the root flag alone does so only while
     *       {@code security.root-flag.enforce} is off;</li>
     *   <li>membership via {@link #validateUserAccess};</li>
     *   <li>A contains a learner role (STUDENT/PARENT/GUARDIAN) and neither ADMIN nor COUNSELLOR
     *       -> deny, whatever else it holds (an admin or counsellor who is also enrolled as a
     *       learner keeps their access), unless the caller holds an admin-assigned role there
     *       ({@link #learnerRoleOverriddenByAssignedRole});</li>
     *   <li>A contains a known staff role -> allow;</li>
     *   <li>else A non-empty -> allow (a custom institute role -- these are staff by construction,
     *       learners are always enrolled with the built-in STUDENT role);</li>
     *   <li>else deny (an empty A is already refused by {@code validateUserAccess} for non-root callers).</li>
     * </ol>
     */
    public void requireStaffAccess(CustomUserDetails user, String instituteId) {
        // Checked first: a shop-only account is never general staff, whatever flags it carries.
        if (isCommerceOnly(user)) {
            throw new ForbiddenException("Access denied: staff role required");
        }
        if (user != null && isPlatformSuperAdmin(user)) {
            return;
        }
        if (user != null && user.isRootUser()) {
            try {
                requireMemberWithoutRootBypass(user, instituteId);
                requireStaffAuthorities(user);
                return;
            } catch (RuntimeException e) {
                if (rootFlagStillAllows(user, instituteId, "root_flag_staff")) {
                    return;
                }
                throw new ForbiddenException("Access denied: staff role required");
            }
        }
        validateUserAccess(user, instituteId);
        requireStaffAuthorities(user);
    }

    /**
     * security.root-flag.enforce (env SECURITY_ROOT_FLAG_ENFORCE), default true. Off: a caller
     * that passes a membership or staff check only because of the root flag is still allowed, and
     * {@code INSTITUTE_GUARD_WOULD_REFUSE ... reason=root_flag_*} is logged. On (or the institute
     * is in security.institute-guards.enforce-institutes): refused.
     */
    @Value("${security.root-flag.enforce:true}")
    private boolean rootFlagEnforced = true;

    private boolean rootFlagStillAllows(CustomUserDetails user, String instituteId, String reason) {
        boolean enforced = rootFlagEnforced || isEnforcedFor(instituteId);
        logWouldRefuse(currentRoute(), user, instituteId, reason, enforced ? "refuse" : "allow");
        return !enforced;
    }

    /** "METHOD /pattern" of the current request, or "unknown". */
    private static String currentRoute() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return "unknown";
        }
        jakarta.servlet.http.HttpServletRequest request = servletAttributes.getRequest();
        Object pattern = request.getAttribute(
                org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String path = pattern != null ? pattern.toString() : request.getRequestURI();
        if (path == null || path.isBlank()) {
            return "unknown";
        }
        return request.getMethod() + ":" + path;
    }

    private void requireStaffAuthorities(CustomUserDetails user) {
        Set<String> authorities = new HashSet<>();
        if (user.getAuthorities() != null) {
            for (GrantedAuthority authority : user.getAuthorities()) {
                if (authority != null && authority.getAuthority() != null) {
                    authorities.add(authority.getAuthority().trim().toUpperCase());
                }
            }
        }
        boolean learner = authorities.stream().anyMatch(LEARNER_ROLE_NAMES::contains);
        if (learner && authorities.stream().noneMatch(LEARNER_OVERRIDING_ROLE_NAMES::contains)
                && !learnerRoleOverriddenByAssignedRole(user)) {
            // A learner principal stays a learner even when it also carries TEACHER
            // (self-signup with allowLearnersToCreateCourses) or stray permission names.
            throw new ForbiddenException("Access denied: staff role required");
        }
        if (authorities.stream().anyMatch(STAFF_ROLE_NAMES::contains)) {
            return;
        }
        // A principal whose only names are commerce roles is shop staff, not general staff:
        // those roles are checked by CommerceAccessGuard on /commerce/v1 and open nothing else.
        // The seeded commerce roles carry no permission names, so "nothing left" means exactly that.
        authorities.removeAll(COMMERCE_ROLE_NAMES);
        if (!authorities.isEmpty()) {
            return;
        }
        throw new ForbiddenException("Access denied: staff role required");
    }

    /** ACTIVE role names a user holds at an institute; absent in tests that build this class by hand. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient instituteRoleUserClient;

    /** For plain-value reads; absent in tests that build this class by hand. */
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    /** The settings text of one institute. */
    private static final String INSTITUTE_SETTINGS_SQL =
            "SELECT CAST(i.setting_json AS text) FROM institutes i WHERE i.id = :id";

    /**
     * The role names (not permission names) {@code userId} holds ACTIVE at {@code instituteId},
     * from auth_service (cached for a minute). Empty optional when they cannot be read.
     */
    protected java.util.Optional<Set<String>> activeRoleNamesAt(String instituteId, String userId) {
        if (instituteRoleUserClient == null) {
            return java.util.Optional.empty();
        }
        return instituteRoleUserClient.findRolesOfUser(instituteId, userId);
    }

    /**
     * Whether the institute lets learners hand themselves TEACHER at signup (course creation by
     * learners). The institute's settings are read as one plain value, so the check loads no
     * institute record: a record loaded here would stay with the request and be handed to
     * whatever reads the institute next. True when there is no such institute, when it has no
     * settings, and when they cannot be read.
     */
    protected boolean learnersMayCreateCourses(String instituteId) {
        if (entityManager == null) {
            return true;
        }
        try {
            jakarta.persistence.Query settings = entityManager.createNativeQuery(INSTITUTE_SETTINGS_SQL);
            // A read only: changes pending in a transaction around it are not written out for it.
            settings.setFlushMode(jakarta.persistence.FlushModeType.COMMIT);
            List<?> stored = settings.setParameter("id", instituteId).getResultList();
            if (stored.isEmpty() || stored.get(0) == null) {
                return true;
            }
            Boolean allowed = vacademy.io.admin_core_service.features.institute.utils.InstituteSettingUtils
                    .isAllowLearnersToCreateCoursesEnabled(stored.get(0).toString());
            return allowed == null || allowed;
        } catch (RuntimeException e) {
            // Unknown: treat TEACHER as possibly self-assigned.
            return true;
        }
    }

    /** Built-in role names a learner can come to hold without an admin assigning them. */
    private static final Set<String> SELF_ASSIGNABLE_ROLE_NAMES = Set.of("TEACHER");

    /**
     * For a principal holding a learner role next to other names: true when the caller also
     * holds, ACTIVE at the {@code clientId} institute, a role that only an admin hands out, so
     * the learner role does not make it a learner principal. Such roles are the custom
     * institute roles (a counsellor or branch role an institute defines, often given to staff
     * who are also enrolled as learners for the CRM) and EVALUATOR / MENTOR. TEACHER counts only
     * when the institute does not let learners create courses, because self-signup assigns
     * {@code [STUDENT, TEACHER]} there.
     *
     * <p>The role names come from auth_service, not from the principal: the principal's
     * authorities mix role names with permission names. A role also has to be among the
     * principal's authorities (both are minted from the same ACTIVE rows). False when anything
     * cannot be read.
     */
    boolean learnerRoleOverriddenByAssignedRole(CustomUserDetails user) {
        String institute = currentClientIdHeader();
        if (user == null || user.getUserId() == null || institute == null || institute.isBlank()) {
            return false;
        }
        Set<String> roles;
        try {
            java.util.Optional<Set<String>> found = activeRoleNamesAt(institute, user.getUserId());
            if (found == null || found.isEmpty()) {
                return false;
            }
            roles = upperCased(found.get());
        } catch (RuntimeException e) {
            return false;
        }
        roles.removeAll(LEARNER_ROLE_NAMES);
        roles.removeAll(COMMERCE_ROLE_NAMES);
        roles.retainAll(authorityNames(user));
        if (roles.isEmpty()) {
            return false;
        }
        roles.removeAll(SELF_ASSIGNABLE_ROLE_NAMES);
        if (!roles.isEmpty()) {
            return true;
        }
        return !learnersMayCreateCourses(institute);
    }

    /**
     * Non-throwing {@link #requireInstituteStaffOrSuperAdmin}: staff of {@code instituteId}
     * (the {@code clientId} header names it and the caller holds a staff role there), or an
     * allowlisted super admin. The root flag is not consulted.
     */
    public boolean isStaffOfInstitute(CustomUserDetails user, String instituteId) {
        try {
            requireInstituteStaffOrSuperAdmin(user, instituteId);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * For a decision the root flag alone makes for {@code instituteId}: logs
     * {@code INSTITUTE_GUARD_WOULD_REFUSE} with {@code reason} and returns whether the root
     * flag still decides ({@code security.root-flag.enforce} off and the institute not in
     * the enforce list). Call it only after the caller failed the check made without the flag.
     */
    public boolean rootFlagAllows(CustomUserDetails user, String instituteId, String reason) {
        return rootFlagStillAllows(user, instituteId, reason);
    }

    /** Same names as CommerceRole.authority() in features/commerce/security. */
    private static final Set<String> COMMERCE_ROLE_NAMES = Set.of("COMMERCE_STORE_MANAGER",
            "COMMERCE_WAREHOUSE_STAFF", "COMMERCE_POS_CASHIER", "COMMERCE_ACCOUNTANT");

    /** For guards that sort authorities into "learner" and "everything else is staff". */
    public static boolean isCommerceRoleName(String authority) {
        return authority != null && COMMERCE_ROLE_NAMES.contains(authority.trim().toUpperCase());
    }

    /** At least one authority, and every one of them a commerce role name. */
    private static boolean isCommerceOnly(CustomUserDetails user) {
        if (user == null || user.getAuthorities() == null || user.getAuthorities().isEmpty()) {
            return false;
        }
        boolean any = false;
        for (GrantedAuthority authority : user.getAuthorities()) {
            if (authority == null || authority.getAuthority() == null || authority.getAuthority().isBlank()) {
                continue;
            }
            if (!isCommerceRoleName(authority.getAuthority())) {
                return false;
            }
            any = true;
        }
        return any;
    }

    /**
     * Non-throwing form of the ADMIN role test, for endpoints that DEGRADE rather than
     * reject -- e.g. the Call Log serves a health verdict to any viewer but withholds the
     * technical detail (which quotes verbatim caller speech) from non-admins.
     * Assumes membership was already validated by the caller.
     */
    public boolean isInstituteAdmin(CustomUserDetails user) {
        if (user == null) return false;
        if (hasAdminAuthority(user) || isPlatformSuperAdmin(user)) return true;
        if (user.isRootUser()) {
            String institute = currentClientIdHeader();
            boolean enforced = rootFlagEnforced || isEnforcedFor(institute);
            logWouldRefuse(currentRoute(), user, institute, "root_flag_admin", enforced ? "refuse" : "allow");
            return !enforced;
        }
        return false;
    }

    /**
     * Non-throwing ADMIN test with NO root-user bypass: the ADMIN authority (minted for the
     * clientId-header institute), or a platform super admin on the allowlist. For endpoints that
     * show admins more than other staff; call it after {@link #requireInstituteStaffOrSuperAdmin}
     * so membership of the institute is already proven. The root flag is not consulted (learners
     * and staff alike carry it).
     */
    public boolean isInstituteAdminOrSuperAdmin(CustomUserDetails user) {
        if (user == null) return false;
        return hasAdminAuthority(user) || isPlatformSuperAdmin(user);
    }

    private static boolean hasAdminAuthority(CustomUserDetails user) {
        return user.getAuthorities() != null && user.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority() != null && a.getAuthority().equalsIgnoreCase("ADMIN"));
    }

    /** The institute named by the request's {@code clientId} header (the one the authorities are for), or null. */
    public String clientInstituteId() {
        return currentClientIdHeader();
    }

    private String currentClientIdHeader() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            return servletAttributes.getRequest().getHeader("clientId");
        }
        return null;
    }
}
