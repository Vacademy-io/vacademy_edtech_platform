package vacademy.io.admin_core_service.features.content_scope.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.BatchInstitute;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.ChapterLink;
import vacademy.io.admin_core_service.features.content_scope.repository.ContentScopeRepository.SlidePlacement;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.slide.dto.SlideDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Branch lectures: who may write which course content.
 *
 * <p>Applies only in an institute whose {@code CONTENT_OWNERSHIP_SETTING.branchLectures} is true,
 * and there only to a branch-scoped caller ({@link BranchScope}: neither ADMIN nor TEACHER, with
 * active faculty mappings naming batches of the institute). Everyone else, every institute with
 * the setting off, and every call with no end-user principal (scheduled jobs, internal and
 * provider callbacks) passes through untouched.
 *
 * <p>For a restricted caller a chapter ("lecture") is <b>own</b> when every batch it is linked to
 * is one of the caller's granted batches; a chapter linked to any other batch is shared and
 * read-only. Slides have no batch of their own, so a slide write is judged by every chapter the
 * slide sits in. Subjects, modules and whole-course operations are shared structure and refused.
 *
 * <p><b>Shared content roles.</b> {@code CONTENT_OWNERSHIP_SETTING.sharedContentRoles} names roles
 * (matched ignoring case) whose restricted members may also change shared content: a chapter is
 * writable when at least one of its batches is granted, a write naming batches needs one granted
 * batch among them, and subjects and modules are open. Chapters linked only to other batches stay
 * read-only, and whole-batch and whole-course operations stay refused. Absent or empty: no change.
 *
 * <p>The institute is resolved from the rows (batch → package → institute), never from a request
 * parameter. Order of work keeps the common case cheap: a caller can only be restricted where
 * they hold a faculty mapping, so those institutes are found first (one indexed lookup, empty for
 * most admins); for each the setting is read, then the role, and only for a branch-scoped caller
 * the grants. Chapters and slides are resolved only for a caller who turned out to be restricted.
 */
@Slf4j
@Component
public class ContentScopeGuard {

    public static final String SHARED_LECTURE =
            "This lecture is shared by other batches. You can add your own lecture instead.";
    public static final String BATCH_NOT_GRANTED =
            "You can add lectures only to the batches assigned to you.";
    public static final String SHARED_STRUCTURE =
            "Subjects and modules are shared by all batches. Only an admin can change them.";
    public static final String COURSE_LEVEL =
            "This changes content shared by all batches. Only an admin can do it.";
    public static final String OTHER_BATCHES_LECTURE =
            "This lecture belongs only to other batches. You can change lectures your own batches use.";

    private static final String BRANCH_LECTURES_NODE = "branchLectures";
    private static final String SHARED_CONTENT_ROLES_NODE = "sharedContentRoles";
    private static final String DELETED = "DELETED";

    /**
     * What the rules mean for one caller in one institute. {@code sharedContent}: a restricted
     * caller holding a role listed in {@code sharedContentRoles}; never true when not restricted.
     */
    public record Scope(boolean enabled, boolean restricted, Set<String> batchIds, boolean sharedContent) {
        static final Scope OFF = new Scope(false, false, Set.of(), false);
        static final Scope OPEN = new Scope(true, false, Set.of(), false);
    }

    private final ContentScopeRepository repository;
    private final BranchScope branchScope;
    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final ObjectMapper objectMapper;

    /**
     * The per-role Display Settings switches an admin can turn off; see {@link TeacherEditPolicy}.
     * Optional so a guard built by hand (tests, tooling) behaves exactly as before.
     */
    @Autowired(required = false)
    private TeacherEditPolicy teacherEditPolicy;

    /**
     * The setting service is looked up on use: it sits upstream of services this guard is
     * injected into (settings save → drip conditions), so a constructor dependency would be a cycle.
     */
    public ContentScopeGuard(ContentScopeRepository repository, BranchScope branchScope,
            ObjectProvider<InstituteSettingService> instituteSettingService, ObjectMapper objectMapper) {
        this.repository = repository;
        this.branchScope = branchScope;
        this.instituteSettingService = instituteSettingService;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ scope

    /** The caller's scope in the institute. Never throws; no principal or no institute = off. */
    public Scope scopeFor(CustomUserDetails user, String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return Scope.OFF;
        }
        JsonNode setting = readSetting(instituteId);
        if (!setting.path(BRANCH_LECTURES_NODE).asBoolean(false)) {
            return Scope.OFF;
        }
        if (!hasPrincipal(user) || !branchScope.isBranchScopedIn(user, instituteId)) {
            return Scope.OPEN;
        }
        List<String> granted = branchScope.grantedBatchIds(user, instituteId);
        if (granted.isEmpty()) {
            return Scope.OPEN;
        }
        boolean sharedContent = sharedContentRoles(setting).stream()
                .anyMatch(role -> branchScope.hasRoleIn(user, instituteId, role));
        return new Scope(true, true, Set.copyOf(granted), sharedContent);
    }

    /** {@code CONTENT_OWNERSHIP_SETTING.branchLectures}; false when absent or unreadable. */
    public boolean branchLecturesEnabled(String instituteId) {
        return readSetting(instituteId).path(BRANCH_LECTURES_NODE).asBoolean(false);
    }

    /** The stored setting; a missing node when absent or unreadable. */
    private JsonNode readSetting(String instituteId) {
        try {
            Object raw = instituteSettingService.getObject().getSettingByInstituteIdAndKey(instituteId,
                    SettingKeyEnums.CONTENT_OWNERSHIP_SETTING.name());
            if (raw == null) {
                return MissingNode.getInstance();
            }
            JsonNode node = objectMapper.valueToTree(raw);
            return node == null ? MissingNode.getInstance() : node;
        } catch (Exception e) {
            log.warn("content_scope.settings_read_failed instituteId={}: {}", instituteId, e.getMessage());
            return MissingNode.getInstance();
        }
    }

    /** {@code sharedContentRoles}: non-blank role names, trimmed; empty when absent or not a list. */
    private static List<String> sharedContentRoles(JsonNode setting) {
        JsonNode roles = setting.path(SHARED_CONTENT_ROLES_NODE);
        if (!roles.isArray()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        roles.forEach(role -> {
            if (role.isTextual() && StringUtils.hasText(role.asText())) {
                names.add(role.asText().trim());
            }
        });
        return names;
    }

    /**
     * The signed-in user of the current HTTP request, or null (no request, or a request with no
     * end user). For write paths reached through services that do not carry the caller.
     */
    public CustomUserDetails requestCaller() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return null;
        }
        try {
            Object user = attributes.getAttribute("user", RequestAttributes.SCOPE_REQUEST);
            return user instanceof CustomUserDetails details ? details : null;
        } catch (Exception e) {
            return null;
        }
    }

    // --------------------------------------------------------------- chapters

    /** Rule 1: a new chapter may be linked only to granted batches. */
    public void requireChapterCreate(CustomUserDetails user, Collection<String> batchIds) {
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        requireBatchesGranted(restricted, batchIds);
    }

    /** {@link #requireChapterCreate} for the comma-separated form the chapter endpoints take. */
    public void requireChapterCreate(CustomUserDetails user, String commaSeparatedBatchIds) {
        requireChapterCreate(user, split(commaSeparatedBatchIds));
    }

    /** Rule 2: only an own chapter may be changed. */
    public void requireChapterWrite(CustomUserDetails user, String chapterId) {
        requireChaptersWrite(user, chapterId == null ? List.of() : List.of(chapterId));
    }

    public void requireChaptersWrite(CustomUserDetails user, Collection<String> chapterIds) {
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        requireChaptersOwn(restricted, chapterIds);
    }

    /** Rule 2, when the call also names batches: an own chapter, and only granted batches. */
    public void requireChapterWrite(CustomUserDetails user, Collection<String> chapterIds,
            Collection<String> batchIds) {
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        requireChaptersOwn(restricted, chapterIds);
        requireBatchesGranted(restricted, batchIds);
    }

    public void requireChapterWrite(CustomUserDetails user, String chapterId, String commaSeparatedBatchIds) {
        requireChapterWrite(user, chapterId == null ? List.of() : List.of(chapterId),
                split(commaSeparatedBatchIds));
    }

    // ----------------------------------------------------------------- slides

    /**
     * Rule 3: a slide write. {@code chapterId} is the chapter the call writes into; an existing
     * {@code slideId} is also judged by every chapter it already sits in, and so is each content
     * row id the client names, because the save paths write whatever ids they are given.
     */
    public void requireSlideWrite(CustomUserDetails user, String chapterId, String slideId, String... sourceIds) {
        slideWrite(user, chapterId, slideId, sourceIds, false);
    }

    /** {@link #requireSlideWrite} for the typed slide endpoints: every content row id in the body. */
    public void requireSlideWrite(CustomUserDetails user, String chapterId, SlideDTO slide) {
        if (!hasPrincipal(user) || slide == null) {
            return;
        }
        slideWrite(user, chapterId, slide.getId(), sourceIdsOf(slide), false);
    }

    /**
     * {@link #requireSlideWrite}, plus the "edit slide content" Display Settings switch (see
     * {@link TeacherEditPolicy}); nothing changes unless an admin switched it off for the role.
     * Only for the routes where a user edits a slide's content in the course editor. Callers that touch a slide for another reason (renaming or removing a live
     * class link, a drip rule, deleting an assessment) stay on {@link #requireSlideWrite}.
     */
    public void requireSlideEdit(CustomUserDetails user, String chapterId, String slideId, String... sourceIds) {
        slideWrite(user, chapterId, slideId, sourceIds, true);
    }

    /** {@link #requireSlideEdit} for the typed slide endpoints: every content row id in the body. */
    public void requireSlideEdit(CustomUserDetails user, String chapterId, SlideDTO slide) {
        if (!hasPrincipal(user) || slide == null) {
            return;
        }
        slideWrite(user, chapterId, slide.getId(), sourceIdsOf(slide), true);
    }

    private void slideWrite(CustomUserDetails user, String chapterId, String slideId, String[] sourceIds,
            boolean teacherRule) {
        Map<String, Scope> restricted = restrictedScopes(user);
        boolean teacherCheck = teacherRule && teacherEditPolicy != null && teacherEditPolicy.mayBeRestricted(user);
        if (restricted.isEmpty() && !teacherCheck) {
            return;
        }
        Set<String> chapterIds = new LinkedHashSet<>();
        if (StringUtils.hasText(chapterId)) {
            chapterIds.add(chapterId);
        }
        if (StringUtils.hasText(slideId)) {
            chapterIds.addAll(chaptersOfSlides(List.of(slideId)));
        }
        // The slide-edit switch is judged by these two only. A content row (document, video, ...) is
        // NOT followed to every chapter that uses it: a teacher's editable copy of a published
        // course shares its content rows with the original, so following them would put the
        // original course in the check and refuse the teacher's own copy.
        Set<String> targetChapterIds = new LinkedHashSet<>(chapterIds);
        List<String> sources = clean(sourceIds == null ? List.of() : Arrays.asList(sourceIds));
        if (!sources.isEmpty() && !restricted.isEmpty()) {
            chapterIds.addAll(repository.findChapterIdsBySourceIds(sources));
        }
        if (teacherCheck) {
            teacherEditPolicy.requireSlideEdit(user, targetChapterIds);
        }
        if (!restricted.isEmpty()) {
            requireChaptersOwn(restricted, chapterIds);
        }
    }

    private static String[] sourceIdsOf(SlideDTO slide) {
        List<String> sources = new ArrayList<>();
        sources.add(slide.getSourceId());
        sources.add(slide.getVideoSlide() == null ? null : slide.getVideoSlide().getId());
        sources.add(slide.getDocumentSlide() == null ? null : slide.getDocumentSlide().getId());
        sources.add(slide.getQuestionSlide() == null ? null : slide.getQuestionSlide().getId());
        sources.add(slide.getAssignmentSlide() == null ? null : slide.getAssignmentSlide().getId());
        sources.add(slide.getQuizSlide() == null ? null : slide.getQuizSlide().getId());
        sources.add(slide.getHtmlVideoSlide() == null ? null : slide.getHtmlVideoSlide().getId());
        sources.add(slide.getAudioSlide() == null ? null : slide.getAudioSlide().getId());
        sources.add(slide.getScormSlide() == null ? null : slide.getScormSlide().getId());
        sources.add(slide.getAssessmentSlide() == null ? null : slide.getAssessmentSlide().getId());
        return sources.toArray(new String[0]);
    }

    /** Rule 3 for calls that name only slides: each is judged by every chapter it sits in. */
    public void requireSlidesWrite(CustomUserDetails user, Collection<String> slideIds) {
        List<String> ids = clean(slideIds);
        if (ids.isEmpty()) {
            return;
        }
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        requireChaptersOwn(restricted, chaptersOfSlides(ids));
    }

    // -------------------------------------------------- structure and courses

    /** Rule 4: subjects and modules are shared structure, refused for a restricted caller. */
    public void requireStructureWrite(CustomUserDetails user, Collection<String> batchIds,
            Collection<String> subjectIds, Collection<String> moduleIds) {
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        Set<String> institutes = new LinkedHashSet<>();
        List<String> batches = clean(batchIds);
        if (!batches.isEmpty()) {
            repository.findBatchInstitutes(batches).forEach(row -> institutes.add(row.getInstituteId()));
        }
        List<String> subjects = clean(subjectIds);
        if (!subjects.isEmpty()) {
            institutes.addAll(repository.findInstituteIdsBySubjectIds(subjects, restricted.keySet()));
        }
        List<String> modules = clean(moduleIds);
        if (!modules.isEmpty()) {
            institutes.addAll(repository.findInstituteIdsByModuleIds(modules, restricted.keySet()));
        }
        refuseIfRestrictedIn(withoutSharedContent(restricted), institutes, SHARED_STRUCTURE);
    }

    /** Whole-batch operations (copy a batch's content): refused for a restricted caller. */
    public void requireUnrestrictedForBatches(CustomUserDetails user, Collection<String> batchIds) {
        List<String> batches = clean(batchIds);
        if (batches.isEmpty()) {
            return;
        }
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        Set<String> institutes = new LinkedHashSet<>();
        repository.findBatchInstitutes(batches).forEach(row -> institutes.add(row.getInstituteId()));
        refuseIfRestrictedIn(restricted, institutes, COURSE_LEVEL);
    }

    /** Whole-course operations (restructure, duplicate, editable copy): refused for a restricted caller. */
    public void requireUnrestrictedForCourse(CustomUserDetails user, String courseId) {
        if (!StringUtils.hasText(courseId)) {
            return;
        }
        Map<String, Scope> restricted = restrictedScopes(user);
        if (restricted.isEmpty()) {
            return;
        }
        refuseIfRestrictedIn(restricted, repository.findInstituteIdsByCourseIds(List.of(courseId)), COURSE_LEVEL);
    }

    // -------------------------------------------------------------- internals

    /**
     * The institutes in which the caller is restricted, with their scope there; empty for almost
     * everyone, and then nothing else is looked up. A caller can only be restricted where they
     * hold a faculty mapping, so those institutes are found first (one lookup on the user_id
     * index, empty for most admins); for each, the setting is read, then the role, then the grants.
     */
    private Map<String, Scope> restrictedScopes(CustomUserDetails user) {
        if (!hasPrincipal(user)) {
            return Map.of();
        }
        List<String> candidates = clean(repository.findInstituteIdsWithFacultyMappings(user.getUserId()));
        if (candidates.isEmpty()) {
            return Map.of();
        }
        Map<String, Scope> restricted = new LinkedHashMap<>();
        for (String instituteId : candidates) {
            Scope scope = scopeFor(user, instituteId);
            if (scope.restricted()) {
                restricted.put(instituteId, scope);
            }
        }
        return restricted;
    }

    /**
     * Every named batch must be granted; for a shared-content caller one granted batch among those
     * named in the institute is enough.
     */
    private void requireBatchesGranted(Map<String, Scope> restricted, Collection<String> batchIds) {
        List<String> batches = clean(batchIds);
        if (batches.isEmpty()) {
            return;
        }
        Map<String, Boolean> anyGrantedByInstitute = new HashMap<>();
        for (BatchInstitute row : repository.findBatchInstitutes(batches)) {
            Scope scope = restricted.get(row.getInstituteId());
            if (scope == null) {
                continue;
            }
            boolean granted = scope.batchIds().contains(row.getBatchId());
            if (scope.sharedContent()) {
                anyGrantedByInstitute.merge(row.getInstituteId(), granted, Boolean::logicalOr);
            } else if (!granted) {
                throw new ForbiddenException(BATCH_NOT_GRANTED);
            }
        }
        if (anyGrantedByInstitute.containsValue(false)) {
            throw new ForbiddenException(BATCH_NOT_GRANTED);
        }
    }

    /**
     * Every chapter must be own. A chapter's live links decide; one with no live link left (deleted
     * everywhere) is judged by its deleted links, so a deleted shared chapter stays shared. A
     * chapter with no link at all belongs to no institute and is not restricted.
     */
    private void requireChaptersOwn(Map<String, Scope> restricted, Collection<String> chapterIds) {
        List<String> ids = clean(chapterIds);
        if (ids.isEmpty()) {
            return;
        }
        List<ChapterLink> links = new ArrayList<>(repository.findLiveChapterLinks(ids));
        Set<String> withLiveLink = new HashSet<>();
        links.forEach(link -> withLiveLink.add(link.getChapterId()));
        List<String> withoutLiveLink = ids.stream().filter(id -> !withLiveLink.contains(id)).toList();
        if (!withoutLiveLink.isEmpty()) {
            links.addAll(repository.findDeletedChapterLinks(withoutLiveLink));
        }
        // Shared-content callers: per chapter and institute, one granted batch is enough.
        Map<String, Boolean> anyGrantedByChapter = new LinkedHashMap<>();
        for (ChapterLink link : links) {
            Scope scope = restricted.get(link.getInstituteId());
            if (scope == null) {
                continue;
            }
            boolean granted = scope.batchIds().contains(link.getBatchId());
            if (scope.sharedContent()) {
                anyGrantedByChapter.merge(link.getChapterId() + "|" + link.getInstituteId(), granted,
                        Boolean::logicalOr);
            } else if (!granted) {
                throw new ForbiddenException(SHARED_LECTURE);
            }
        }
        if (anyGrantedByChapter.containsValue(false)) {
            throw new ForbiddenException(OTHER_BATCHES_LECTURE);
        }
    }

    /** The restricted scopes whose caller may not change shared structure (no shared-content role). */
    private static Map<String, Scope> withoutSharedContent(Map<String, Scope> restricted) {
        Map<String, Scope> kept = new LinkedHashMap<>();
        restricted.forEach((instituteId, scope) -> {
            if (!scope.sharedContent()) {
                kept.put(instituteId, scope);
            }
        });
        return kept;
    }

    private void refuseIfRestrictedIn(Map<String, Scope> restricted, Collection<String> instituteIds, String message) {
        for (String instituteId : instituteIds) {
            if (restricted.containsKey(instituteId)) {
                throw new ForbiddenException(message);
            }
        }
    }

    /** Chapters holding the slides: per slide its live placements, or the deleted ones when none is live. */
    private Set<String> chaptersOfSlides(Collection<String> slideIds) {
        Set<String> chapterIds = new LinkedHashSet<>();
        Set<String> placed = new HashSet<>();
        for (SlidePlacement placement : repository.findLiveSlidePlacements(slideIds)) {
            placed.add(placement.getSlideId());
            chapterIds.add(placement.getChapterId());
        }
        List<String> notPlaced = slideIds.stream().filter(id -> !placed.contains(id)).toList();
        if (!notPlaced.isEmpty()) {
            repository.findDeletedSlidePlacements(notPlaced).forEach(p -> chapterIds.add(p.getChapterId()));
        }
        return chapterIds;
    }

    private static boolean hasPrincipal(CustomUserDetails user) {
        return user != null && StringUtils.hasText(user.getUserId());
    }

    private static List<String> split(String commaSeparated) {
        return commaSeparated == null ? List.of() : Arrays.asList(commaSeparated.split(","));
    }

    private static List<String> clean(Collection<String> ids) {
        if (ids == null) {
            return List.of();
        }
        return ids.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
    }
}
