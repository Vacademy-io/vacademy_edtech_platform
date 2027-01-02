package vacademy.io.admin_core_service.features.suborg.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.faculty.dto.SubOrgAccessRow;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.entity.InstituteSubOrg;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.suborg.entity.SubOrgGrantedRole;
import vacademy.io.admin_core_service.features.suborg.entity.SubOrgPausedRole;
import vacademy.io.admin_core_service.features.suborg.repository.SubOrgGrantedRoleRepository;
import vacademy.io.admin_core_service.features.suborg.repository.SubOrgPausedRoleRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Keeps a sub-org member's login role at the parent institute in step with their sub-org
 * access.
 *
 * <p>A sub-org admin or team member holds a role (often ADMIN) at the PARENT institute; only
 * their ACTIVE SUB_ORG access rows narrow that role to their own sub-org. When the last of
 * those rows ends the role must stop too, or the person is left with it unnarrowed: a
 * removed partner would become staff of the whole institute.
 *
 * <p>Only roles that came with the sub-org access are paused. Someone who was already on the
 * institute's own staff keeps their role (see {@link #cameWithSubOrgAccess}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubOrgRoleAccessService {

    private static final String ACTIVE = "ACTIVE";
    private static final String DISABLED = "DISABLED";
    private static final Set<String> LIVE_ROLE_STATUSES = Set.of("ACTIVE", "INVITED");
    /** Built-in roles that open the whole institute. */
    private static final Set<String> SYSTEM_ROLES = Set.of("ADMIN", "TEACHER");
    private static final String LEARNER_ROLE = "STUDENT";

    /**
     * How far apart the role and the first access row may have been created and still belong
     * together. Before: an institute's owner can set up a sub-org with their own account an
     * hour after signing up, so a system role gets minutes only. After: a paid sub-org's
     * rows can be written before the role is.
     */
    private static final Duration SYSTEM_ROLE_BEFORE = Duration.ofMinutes(15);
    private static final Duration CUSTOM_ROLE_BEFORE = Duration.ofHours(24);
    private static final Duration ROLE_AFTER = Duration.ofHours(24);

    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final InstituteSubOrgRepository instituteSubOrgRepository;
    private final SubOrgPausedRoleRepository pausedRoleRepository;
    private final SubOrgGrantedRoleRepository grantedRoleRepository;
    private final AuthService authService;
    private final PlatformTransactionManager transactionManager;

    /** The auth and this service's clocks may differ by a little. */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(2);

    /**
     * What happened to the parent-institute roles, by user id. {@code kept} are staff roles
     * the person held apart from the sub-org, which now apply to the whole institute.
     */
    public record Outcome(Map<String, List<String>> paused, Map<String, List<String>> kept) {
        public static final Outcome NONE = new Outcome(Map.of(), Map.of());
    }

    /**
     * Call after access rows of {@code subOrgId} ended, in the same transaction. Whoever has
     * no ACTIVE sub-org access left under a parent of it loses the roles that came with it.
     * The parents are read from the sub-org's links: an institute named in a request may be
     * another one ({@code instituteId} is only looked at as well). THROWS when auth_service
     * cannot be asked or told, so the caller's change rolls back and the person stays narrowed.
     * Whenever that transaction does not commit, the roles paused here are given back.
     */
    @Transactional
    public Outcome accessEnded(String instituteId, String subOrgId, Collection<String> userIds, String reason) {
        Set<String> institutes = parentsOf(subOrgId);
        if (StringUtils.hasText(instituteId)) institutes.add(instituteId);
        Map<String, List<String>> paused = new LinkedHashMap<>();
        Map<String, List<String>> kept = new LinkedHashMap<>();
        for (String institute : institutes) {
            Outcome here = accessEndedAt(institute, subOrgId, userIds, reason);
            here.paused().forEach((user, roles) -> paused.merge(user, roles, SubOrgRoleAccessService::both));
            here.kept().forEach((user, roles) -> kept.merge(user, roles, SubOrgRoleAccessService::both));
        }
        return new Outcome(paused, kept);
    }

    private static List<String> both(List<String> a, List<String> b) {
        Set<String> all = new LinkedHashSet<>(a);
        all.addAll(b);
        return List.copyOf(all);
    }

    private Outcome accessEndedAt(String instituteId, String subOrgId, Collection<String> userIds, String reason) {
        List<String> people = userIds == null ? List.of()
                : userIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (people.isEmpty() || !StringUtils.hasText(instituteId)) {
            return Outcome.NONE;
        }
        Map<String, List<SubOrgAccessRow>> rowsByUser = facultyMappingRepository
                .findSubOrgAccessRowsUnderInstitute(people, instituteId).stream()
                .collect(Collectors.groupingBy(SubOrgAccessRow::getUserId, LinkedHashMap::new, Collectors.toList()));

        // Decide for everyone first: a lookup that fails must not leave half of them paused.
        Map<String, List<String>> toPause = new LinkedHashMap<>();
        Map<String, List<String>> kept = new LinkedHashMap<>();
        rowsByUser.forEach((userId, rows) -> {
            if (rows.stream().anyMatch(r -> ACTIVE.equalsIgnoreCase(r.getStatus()))) {
                return; // still narrowed to another sub-org (or course) of this institute
            }
            decide(instituteId, userId, rows, toPause, kept);
        });

        Map<String, List<String>> done = new LinkedHashMap<>();
        if (!toPause.isEmpty()) {
            // The caller goes on after this and may still fail; so may a second parent.
            ifNotCommitted("give back roles paused at " + instituteId, () -> done.forEach((userId, roles) -> {
                if (isNarrowed(instituteId, userId)) {
                    giveBack(instituteId, Map.of(userId, roles));
                }
            }));
        }
        try {
            toPause.forEach((userId, roles) -> {
                done.put(userId, roles); // before the call: a timed-out call may still have applied
                authService.updateRoleStatusForRoles(instituteId, userId, roles, DISABLED);
            });
            List<SubOrgPausedRole> records = new ArrayList<>();
            toPause.forEach((userId, roles) -> roles.forEach(
                    role -> records.add(pausedRole(userId, instituteId, subOrgId, role, reason))));
            pausedRoleRepository.saveAllAndFlush(records);
        } catch (RuntimeException e) {
            giveBack(instituteId, done);
            throw e;
        }
        if (!toPause.isEmpty() || !kept.isEmpty()) {
            log.info("Sub-org access ended institute={} subOrg={} reason={} pausedRoles={} keptRoles={}",
                    instituteId, subOrgId, reason, toPause, kept);
        }
        return new Outcome(toPause, kept);
    }

    /** {@link #accessEnded(String, String, Collection, String)} under every institute the sub-org is linked to. */
    @Transactional
    public void accessEndedUnderEveryParent(String subOrgId, Collection<String> userIds, String reason) {
        accessEnded(null, subOrgId, userIds, reason);
    }

    /**
     * Call after ACTIVE access rows of {@code subOrgId} were written. Gives back the roles
     * {@link #accessEnded} paused, limited to:
     * <ul>
     *   <li>the roles being granted now ({@code grantedRoles}), wherever they were paused;</li>
     *   <li>with {@code restoreSubOrgRoles}, every role paused at a parent of this sub-org: a
     *       person of two sub-orgs has it recorded against the one that ended last.</li>
     * </ul>
     */
    @Transactional
    public void accessGranted(String subOrgId, Collection<String> userIds, Collection<String> grantedRoles,
                              boolean restoreSubOrgRoles) {
        List<String> people = userIds == null ? List.of()
                : userIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (people.isEmpty() || !StringUtils.hasText(subOrgId)) {
            return;
        }
        for (String instituteId : parentsOf(subOrgId)) {
            List<SubOrgPausedRole> paused = pausedRoleRepository
                    .findByUserIdInAndInstituteIdAndRestoredAtIsNull(people, instituteId).stream()
                    .filter(p -> restoreSubOrgRoles
                            || (grantedRoles != null && grantedRoles.stream()
                                    .anyMatch(r -> p.getRoleName().equalsIgnoreCase(r))))
                    .toList();
            if (paused.isEmpty()) continue;
            // Never give a role back to someone it would not be narrowed for.
            Set<String> narrowed = facultyMappingRepository
                    .findSubOrgAccessRowsUnderInstitute(people, instituteId).stream()
                    .filter(r -> ACTIVE.equalsIgnoreCase(r.getStatus()))
                    .map(SubOrgAccessRow::getUserId)
                    .collect(Collectors.toSet());
            Map<String, List<SubOrgPausedRole>> byUser = paused.stream()
                    .filter(p -> narrowed.contains(p.getUserId()))
                    .collect(Collectors.groupingBy(SubOrgPausedRole::getUserId));
            byUser.forEach((userId, records) -> {
                List<String> roles = records.stream().map(SubOrgPausedRole::getRoleName).distinct().toList();
                // The rows that narrow the role go when the caller's transaction does.
                ifNotCommitted("pause roles given back at " + instituteId, () -> {
                    if (!isNarrowed(instituteId, userId)) {
                        authService.updateRoleStatusForRoles(instituteId, userId, roles, DISABLED);
                    }
                });
                try {
                    authService.updateRoleStatusForRoles(instituteId, userId, roles, ACTIVE);
                } catch (RuntimeException e) {
                    // Less access than granted, never more: the record stays open, so granting
                    // again retries, and an admin can enable the role on the team screen.
                    log.error("Could not give back roles {} of user {} at institute {}: {}",
                            roles, userId, instituteId, e.getMessage());
                    return;
                }
                Timestamp now = Timestamp.from(Instant.now());
                records.forEach(r -> r.setRestoredAt(now));
                pausedRoleRepository.saveAll(records);
                log.info("Sub-org access granted institute={} subOrg={} user={} restoredRoles={}",
                        instituteId, subOrgId, userId, roles);
            });
        }
    }

    /**
     * Call right after a sign-up created or fetched the account of a sub-org's admin. The
     * account and its roles live in auth_service and stay when the rest of the sign-up fails
     * (a refused payment order, say), while the access rows that narrow them roll back. If
     * this transaction does not commit, the roles it gave ({@code roles}, granted since
     * {@code startedAt}, UTC) are paused; signing up again restores them.
     */
    public void withdrawRolesIfSignUpFails(String instituteId, String subOrgId, String userId,
                                           Collection<String> roles, LocalDateTime startedAt) {
        if (roles == null || roles.isEmpty() || !StringUtils.hasText(userId)) {
            return;
        }
        List<String> asked = List.copyOf(roles);
        ifNotCommitted("withdraw sign-up roles " + asked + " of user " + userId + " at " + instituteId,
                () -> withdraw(instituteId, subOrgId, userId, asked, startedAt));
    }

    /**
     * Runs {@code undo} in a transaction of its own when the current one does not commit.
     * auth_service has already applied what it was told and does not roll back with us.
     */
    private void ifNotCommitted(String what, Runnable undo) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) return;
                try {
                    TransactionTemplate own = new TransactionTemplate(transactionManager);
                    own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    own.executeWithoutResult(tx -> undo.run());
                } catch (RuntimeException e) {
                    log.error("Rolled back, but could not {}: {}", what, e.getMessage());
                }
            }
        });
    }

    /** Remembers that this role is one the person did not have before joining the sub-org's team. */
    @Transactional
    public void roleCameWithSubOrg(String instituteId, String subOrgId, String userId, String roleName) {
        if (cameByRecord(instituteId, userId).contains(roleName.toUpperCase())) return;
        SubOrgGrantedRole record = new SubOrgGrantedRole();
        record.setUserId(userId);
        record.setInstituteId(instituteId);
        record.setSubOrgId(subOrgId);
        record.setRoleName(roleName);
        record.setGrantedAt(Timestamp.from(Instant.now()));
        grantedRoleRepository.save(record);
    }

    private Set<String> cameByRecord(String instituteId, String userId) {
        return grantedRoleRepository.findByUserIdAndInstituteId(userId, instituteId).stream()
                .map(r -> r.getRoleName().toUpperCase()).collect(Collectors.toSet());
    }

    /** Whether {@link #accessEnded} paused this role ({@code null}: any role) and it is still paused. */
    public boolean hasPausedRole(String instituteId, String userId, String roleName) {
        return pausedRoleRepository.findByUserIdInAndInstituteIdAndRestoredAtIsNull(List.of(userId), instituteId)
                .stream().anyMatch(p -> roleName == null || roleName.equalsIgnoreCase(p.getRoleName()));
    }

    /**
     * A row this person has or had as an admin or team member of a sub-org of the institute.
     * New rows for them must stay recognisable as a member's.
     */
    public Optional<SubOrgAccessRow> memberRow(String instituteId, String userId) {
        return facultyMappingRepository.findSubOrgAccessRowsUnderInstitute(List.of(userId), instituteId).stream()
                .filter(SubOrgRoleAccessService::isMemberRow)
                .findFirst();
    }

    /**
     * Whether this person was ADMIN of the institute before they joined any sub-org of it, as an
     * owner who set up a branch with their own account. False when the dates do not say so.
     */
    public boolean wasAdminBefore(String instituteId, String userId) {
        Optional<LocalDateTime> joined = facultyMappingRepository
                .findSubOrgAccessRowsUnderInstitute(List.of(userId), instituteId).stream()
                .filter(SubOrgRoleAccessService::isMemberRow)
                .map(SubOrgAccessRow::getCreatedAt).filter(java.util.Objects::nonNull)
                .map(Timestamp::toLocalDateTime).min(LocalDateTime::compareTo);
        return joined.isPresent() && authService.getRoleMembershipsStrict(userId).stream()
                .filter(r -> instituteId.equals(r.get("institute_id")) && ACTIVE.equals(r.get("status"))
                        && "ADMIN".equalsIgnoreCase(r.get("role_name")))
                .map(r -> parse(r.get("created_at")))
                .anyMatch(since -> since != null && since.isBefore(joined.get().minus(SYSTEM_ROLE_BEFORE)));
    }

    private void withdraw(String instituteId, String subOrgId, String userId, List<String> asked,
                          LocalDateTime startedAt) {
        if (isNarrowed(instituteId, userId)) return;
        List<String> given = authService.getRoleMembershipsStrict(userId).stream()
                .filter(r -> instituteId.equals(r.get("institute_id")) && ACTIVE.equals(r.get("status")))
                .filter(r -> r.get("role_name") != null && !LEARNER_ROLE.equalsIgnoreCase(r.get("role_name"))
                        && asked.stream().anyMatch(r.get("role_name")::equalsIgnoreCase))
                .filter(r -> {
                    LocalDateTime since = parse(r.get("created_at"));
                    return since != null && !since.isBefore(startedAt.minus(CLOCK_SKEW));
                })
                .map(r -> r.get("role_name"))
                .distinct()
                .toList();
        if (given.isEmpty()) return;
        authService.updateRoleStatusForRoles(instituteId, userId, given, DISABLED);
        pausedRoleRepository.saveAll(given.stream()
                .map(role -> pausedRole(userId, instituteId, subOrgId, role, "SIGN_UP_FAILED")).toList());
        log.warn("Sign-up for sub-org {} failed: withdrew roles {} of user {} at institute {}",
                subOrgId, given, userId, instituteId);
    }

    /** Refuses to go on when a sub-org's new admin has no access row to narrow their role. */
    @Transactional
    public void requireNarrowed(String instituteId, String userId) {
        if (!isNarrowed(instituteId, userId)) {
            throw new VacademyException("Partner access could not be set up. Please try again.");
        }
    }

    private boolean isNarrowed(String instituteId, String userId) {
        return facultyMappingRepository.findSubOrgAccessRowsUnderInstitute(List.of(userId), instituteId).stream()
                .anyMatch(r -> ACTIVE.equalsIgnoreCase(r.getStatus()));
    }

    private void decide(String instituteId, String userId, List<SubOrgAccessRow> rows,
                        Map<String, List<String>> toPause, Map<String, List<String>> kept) {
        List<SubOrgAccessRow> memberRows = rows.stream().filter(SubOrgRoleAccessService::isMemberRow).toList();
        Set<String> pause = new LinkedHashSet<>();
        Set<String> keep = new LinkedHashSet<>();
        Set<String> cameByRecord = cameByRecord(instituteId, userId);
        for (Map<String, String> role : authService.getRoleMembershipsStrict(userId)) {
            String name = role.get("role_name");
            if (!instituteId.equals(role.get("institute_id")) || !StringUtils.hasText(name)
                    || LEARNER_ROLE.equalsIgnoreCase(name) || !LIVE_ROLE_STATUSES.contains(role.get("status"))) {
                continue;
            }
            if (cameByRecord.contains(name.toUpperCase()) || cameWithSubOrgAccess(role, memberRows)) {
                pause.add(name);
            } else {
                keep.add(name);
            }
        }
        // The endpoint pauses by name, so a name held twice must not take the kept one along.
        pause.removeAll(keep);
        if (pause.contains("ADMIN") && isOnlyAdmin(instituteId, userId)) {
            log.warn("Kept ADMIN of user {} at institute {}: nobody else there holds it", userId, instituteId);
            pause.remove("ADMIN");
            keep.add("ADMIN");
        }
        if (!pause.isEmpty()) toPause.put(userId, List.copyOf(pause));
        if (!keep.isEmpty()) kept.put(userId, List.copyOf(keep));
    }

    /**
     * Rows of a sub-org's own admin or team member. Staff of the institute who were merely
     * assigned a sub-org to look after have rows with neither an admin type nor a name.
     */
    private static boolean isMemberRow(SubOrgAccessRow row) {
        return (row.getUserType() != null && row.getUserType().toUpperCase().contains("ADMIN"))
                || StringUtils.hasText(row.getName());
    }

    private static boolean cameWithSubOrgAccess(Map<String, String> role, List<SubOrgAccessRow> memberRows) {
        boolean system = SYSTEM_ROLES.contains(role.get("role_name").toUpperCase());
        String roleId = role.get("role_id");
        LocalDateTime granted = parse(role.get("created_at"));
        // The row names this very role, unless the person already had it when they joined.
        if (!system && memberRows.stream().anyMatch(r -> roleId != null && roleId.equals(r.getTypeId())
                && (granted == null || r.getCreatedAt() == null
                    || !granted.isBefore(r.getCreatedAt().toLocalDateTime().minus(CUSTOM_ROLE_BEFORE))))) {
            return true;
        }
        if (granted == null) {
            return false;
        }
        Duration before = system ? SYSTEM_ROLE_BEFORE : CUSTOM_ROLE_BEFORE;
        return memberRows.stream()
                .map(SubOrgAccessRow::getCreatedAt)
                .filter(java.util.Objects::nonNull)
                .map(Timestamp::toLocalDateTime)
                .anyMatch(row -> !granted.isBefore(row.minus(before)) && !granted.isAfter(row.plus(ROLE_AFTER)));
    }

    private static LocalDateTime parse(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        try {
            return LocalDateTime.parse(raw);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private boolean isOnlyAdmin(String instituteId, String userId) {
        return authService.getActiveUserIdsByRoles(instituteId, List.of("ADMIN")).stream()
                .allMatch(userId::equals);
    }

    private void giveBack(String instituteId, Map<String, List<String>> paused) {
        paused.forEach((userId, roles) -> {
            try {
                authService.updateRoleStatusForRoles(instituteId, userId, roles, ACTIVE);
            } catch (RuntimeException e) {
                log.error("Could not give back roles {} of user {} at institute {}: {}",
                        roles, userId, instituteId, e.getMessage());
            }
        });
    }

    private Set<String> parentsOf(String subOrgId) {
        return instituteSubOrgRepository.findBySuborgId(subOrgId).stream()
                .map(InstituteSubOrg::getInstituteId)
                .filter(StringUtils::hasText)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static SubOrgPausedRole pausedRole(String userId, String instituteId, String subOrgId,
                                               String role, String reason) {
        SubOrgPausedRole record = new SubOrgPausedRole();
        record.setUserId(userId);
        record.setInstituteId(instituteId);
        record.setSubOrgId(subOrgId);
        record.setRoleName(role);
        record.setReason(reason);
        record.setPausedAt(Timestamp.from(Instant.now()));
        return record;
    }
}
