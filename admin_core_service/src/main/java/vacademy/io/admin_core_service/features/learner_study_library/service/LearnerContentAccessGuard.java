package vacademy.io.admin_core_service.features.learner_study_library.service;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side enrollment check for the authenticated learner content endpoints that name a
 * package session (LearnerStudyLibraryController). The learner app hides courses a learner is
 * not enrolled in, but without this check the API serves any package session's subjects,
 * modules, chapters and slides to any signed-in user.
 *
 * <p>{@code learner.content.enrollment-guard.mode} (env LEARNER_CONTENT_ENROLLMENT_GUARD_MODE):
 * <ul>
 *   <li>{@code off}: nothing is checked.</li>
 *   <li>{@code log}: every request the check would refuse writes one
 *       {@code CONTENT_GUARD_WOULD_REFUSE} line and goes through unchanged. Nothing is refused.</li>
 *   <li>{@code enforce} (default): those requests are refused (403).</li>
 * </ul>
 * A mode set to an empty value means log, or enforce with the old
 * {@code learner.content.enrollment-guard.enabled=true}.
 *
 * <p>Allowed, and never logged:
 * <ul>
 *   <li>a live membership in the package session: an ACTIVE mapping that is not an
 *       abandoned-cart / failed-payment placeholder (the rule of
 *       {@link StudentSessionInstituteGroupMappingRepository#existsActiveMembership}). Free,
 *       invite, access-pass and paid enrolments all end in such a row;</li>
 *   <li>staff of the institute that owns the package session, or an allowlisted platform super
 *       admin ({@link InstituteAccessValidator#requireInstituteStaffOrSuperAdmin}). The root flag
 *       is not read: learners carry it too;</li>
 *   <li>a service-to-service call with valid client credentials;</li>
 *   <li>in-process calls without a principal (HTTP routes always carry one), and requests that
 *       name no package session or one that does not exist (they read nothing).</li>
 *   <li>{@link #requireEnrolledOrInvitePlaceholder} only (the subject list): a course's invite
 *       placeholder package session (status INVITED) read by a learner who has a row in it. Every
 *       course has one; it holds invite rows, and after enrolment the learner's row there is
 *       DELETED while the live row sits in the real batch. The learner app can still name it as
 *       the learner's default batch. It carries no content, so the read returns nothing.</li>
 * </ul>
 *
 * <p>Chapter routes ({@link #requireChapterAccess}): a live membership in any package session the
 * chapter is mapped to, or staff of an institute owning one of them. A chapter mapped nowhere is
 * let through (no owner to check against).
 *
 * <p>The outline routes (init-details, modules-with-chapters) are not checked: they return the
 * same outline the open endpoints serve without a login, plus the caller's own progress.
 *
 * <p>Free preview lessons and the public course outline are served by the open endpoints
 * ({@code /open/v1/free-preview}, {@code /open/v1/learner-study-library}), which this guard does
 * not touch; the routes it guards return the whole course, so they are not opened for previews.
 */
@Slf4j
@Component
public class LearnerContentAccessGuard {

    public enum Mode { OFF, LOG, ENFORCE }

    /** Same line at most once a minute per (route, reason, user, package session). */
    private static final long DEDUPE_MILLIS = 60_000L;
    private static final int DEDUPE_MAX_KEYS = 10_000;

    private final StudentSessionInstituteGroupMappingRepository membershipRepository;
    private final PackageSessionRepository packageSessionRepository;
    private final InstituteAccessValidator instituteAccessValidator;
    private final OpenRouteGuard internalClients;
    private final Mode mode;
    private final Map<String, Long> recentlyLogged = new ConcurrentHashMap<>();

    @Autowired
    public LearnerContentAccessGuard(StudentSessionInstituteGroupMappingRepository membershipRepository,
                                     PackageSessionRepository packageSessionRepository,
                                     InstituteAccessValidator instituteAccessValidator,
                                     OpenRouteGuard internalClients,
                                     @Value("${learner.content.enrollment-guard.mode:enforce}") String mode,
                                     @Value("${learner.content.enrollment-guard.enabled:false}") boolean legacyEnabled) {
        this.membershipRepository = membershipRepository;
        this.packageSessionRepository = packageSessionRepository;
        this.instituteAccessValidator = instituteAccessValidator;
        this.internalClients = internalClients;
        this.mode = resolveMode(mode, legacyEnabled);
        log.info("[content-guard] learner content enrollment guard mode={}", this.mode);
    }

    /** A mode wins (not set = enforce); an empty one leaves it to the old boolean (true = enforce), else log. */
    static Mode resolveMode(String mode, boolean legacyEnabled) {
        if (StringUtils.hasText(mode)) {
            switch (mode.trim().toLowerCase(Locale.ROOT)) {
                case "off":
                    return Mode.OFF;
                case "log":
                    return Mode.LOG;
                case "enforce":
                    return Mode.ENFORCE;
                default:
                    log.warn("[content-guard] unknown mode '{}', using log", mode);
                    return Mode.LOG;
            }
        }
        return legacyEnabled ? Mode.ENFORCE : Mode.LOG;
    }

    public Mode mode() {
        return mode;
    }

    /**
     * Checks that {@code user} may read the content of {@code packageSessionId}. In log mode a
     * refusal is only written to the log; in enforce mode it throws {@link ForbiddenException}.
     *
     * @param route the route template, e.g. {@code GET /v1/learner-study-library/init-details}
     */
    public void requireEnrolled(String route, CustomUserDetails user, String packageSessionId) {
        check(route, user, packageSessionId, false);
    }

    /**
     * {@link #requireEnrolled}, and also lets a learner with a row in the course's invite
     * placeholder package session read it (it holds no content). For the subject list only:
     * the learner app's default batch can be that placeholder after enrolment.
     */
    public void requireEnrolledOrInvitePlaceholder(String route, CustomUserDetails user, String packageSessionId) {
        check(route, user, packageSessionId, true);
    }

    /**
     * Checks that {@code user} may read the slides of {@code chapterId}: a live membership in a
     * package session the chapter is mapped to, or staff of an institute owning one.
     */
    public void requireChapterAccess(String route, CustomUserDetails user, String chapterId) {
        if (mode == Mode.OFF || user == null || !StringUtils.hasText(chapterId)) {
            return;
        }
        Refusal refusal;
        try {
            refusal = chapterRefusal(user, chapterId);
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            log.warn("[content-guard] check failed route={} chapter={}: {}",
                    route, safeId(chapterId), e.getClass().getSimpleName());
            return;
        }
        decide(route, user, refusal, "-", chapterId);
    }

    private void check(String route, CustomUserDetails user, String packageSessionId, boolean placeholderOk) {
        if (mode == Mode.OFF || user == null || !StringUtils.hasText(packageSessionId)) {
            return;
        }
        Refusal refusal;
        try {
            refusal = refusal(user, packageSessionId, placeholderOk);
        } catch (RuntimeException e) {
            if (mode == Mode.ENFORCE) {
                throw e;
            }
            // Log mode never changes a response, not even when a lookup fails.
            log.warn("[content-guard] check failed route={} package_session={}: {}",
                    route, safeId(packageSessionId), e.getClass().getSimpleName());
            return;
        }
        decide(route, user, refusal, packageSessionId, null);
    }

    private void decide(String route, CustomUserDetails user, Refusal refusal, String packageSessionId, String chapterId) {
        if (refusal == null) {
            return;
        }
        if (mode == Mode.ENFORCE) {
            log.info("[content-guard] refused reason={} route={} user={} institute={} package_session={}{}",
                    refusal.reason(), route, userHash(user.getUserId()), safeId(refusal.instituteId()),
                    safeId(packageSessionId), chapterSuffix(chapterId));
            throw new ForbiddenException("You are not enrolled in this course");
        }
        logWouldRefuse(route, refusal, user, packageSessionId, chapterId);
    }

    private record Refusal(String reason, String instituteId) {}

    /** Null when the caller may read the package session's content. */
    private Refusal refusal(CustomUserDetails user, String packageSessionId, boolean placeholderOk) {
        if (StringUtils.hasText(user.getUserId())
                && membershipRepository.existsActiveMembership(user.getUserId(), List.of(packageSessionId))) {
            return null;
        }
        String institute = packageSessionRepository.findInstituteIdByPackageSessionId(packageSessionId).orElse(null);
        if (institute == null) {
            // No such package session (or no owning course): the routes return nothing for it.
            return null;
        }
        if (isStaffOf(user, institute) || isInternalClient()) {
            return null;
        }
        List<Object[]> rows = membershipRows(user, packageSessionId);
        if (placeholderOk && !rows.isEmpty() && isInvitePlaceholder(packageSessionId)) {
            return null;
        }
        return new Refusal(membershipReason(user, rows), institute);
    }

    /** Null when the caller may read the chapter's slides. */
    private Refusal chapterRefusal(CustomUserDetails user, String chapterId) {
        if (StringUtils.hasText(user.getUserId())
                && membershipRepository.existsActiveMembershipForChapter(user.getUserId(), chapterId)) {
            return null;
        }
        List<String> institutes = packageSessionRepository.findInstituteIdsByChapterId(chapterId);
        if (institutes == null || institutes.isEmpty()) {
            // Mapped to no batch: no course owns it, so there is no one to check against.
            return null;
        }
        if (isInternalClient()) {
            return null;
        }
        for (String institute : institutes) {
            if (isStaffOf(user, institute)) {
                return null;
            }
        }
        return new Refusal(StringUtils.hasText(user.getUserId()) ? "chapter_not_enrolled" : "no_user_id",
                institutes.get(0));
    }

    private boolean isInvitePlaceholder(String packageSessionId) {
        return packageSessionRepository.findStatusByPackageSessionId(packageSessionId)
                .map(status -> "INVITED".equalsIgnoreCase(status))
                .orElse(false);
    }

    /** Institute staff or allowlisted super admin, by the shared rule (no root-flag bypass). */
    private boolean isStaffOf(CustomUserDetails user, String instituteId) {
        try {
            instituteAccessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
            return true;
        } catch (RuntimeException notStaff) {
            return false;
        }
    }

    private boolean isInternalClient() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return false;
        }
        HttpServletRequest request = servletAttributes.getRequest();
        return internalClients != null && internalClients.isInternalClient(request);
    }

    /** [status, type] of the learner's rows in the package session; empty when none or on a lookup error. */
    private List<Object[]> membershipRows(CustomUserDetails user, String packageSessionId) {
        if (!StringUtils.hasText(user.getUserId())) {
            return List.of();
        }
        try {
            List<Object[]> rows = membershipRepository.findStatusAndTypeByUserIdAndPackageSessionId(
                    user.getUserId(), packageSessionId);
            return rows == null ? List.of() : rows;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** Why the learner's rows in the package session do not count, e.g. not_enrolled, status_expired. */
    private String membershipReason(CustomUserDetails user, List<Object[]> rows) {
        if (!StringUtils.hasText(user.getUserId())) {
            return "no_user_id";
        }
        if (rows.isEmpty()) {
            return "not_enrolled";
        }
        // ACTIVE placeholders (abandoned cart / failed payment) are named by type; others by status.
        String reason = null;
        for (Object[] row : rows) {
            String status = row.length > 0 && row[0] != null ? row[0].toString() : "";
            String type = row.length > 1 && row[1] != null ? row[1].toString() : "";
            String candidate = "ACTIVE".equalsIgnoreCase(status) && StringUtils.hasText(type)
                    ? "type_" + type : "status_" + (status.isEmpty() ? "null" : status);
            if (reason == null || candidate.compareTo(reason) < 0) {
                reason = candidate;
            }
        }
        return reason.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
    }

    private void logWouldRefuse(String route, Refusal refusal, CustomUserDetails user, String packageSessionId,
                                String chapterId) {
        String reason = refusal.reason();
        String institute = refusal.instituteId();
        String userHash = userHash(user.getUserId());
        String key = route + '|' + reason + '|' + userHash + '|' + packageSessionId + '|' + chapterId;
        long now = System.currentTimeMillis();
        Long last = recentlyLogged.get(key);
        if (last != null && now - last < DEDUPE_MILLIS) {
            return;
        }
        if (recentlyLogged.size() >= DEDUPE_MAX_KEYS) {
            recentlyLogged.clear();
        }
        recentlyLogged.put(key, now);
        log.warn("CONTENT_GUARD_WOULD_REFUSE reason={} route={} user={} institute={} package_session={}{}",
                reason, route, userHash, safeId(institute), safeId(packageSessionId), chapterSuffix(chapterId));
    }

    /** " chapter=<id>" for chapter routes, empty otherwise (keeps the package-session line unchanged). */
    private static String chapterSuffix(String chapterId) {
        return chapterId == null ? "" : " chapter=" + safeId(chapterId);
    }

    /** First 12 hex characters of sha256(userId); "-" when there is none. */
    static String userHash(String userId) {
        if (!StringUtils.hasText(userId)) {
            return "-";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(userId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            return "-";
        }
    }

    private static String safeId(String id) {
        if (!StringUtils.hasText(id)) {
            return "-";
        }
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
