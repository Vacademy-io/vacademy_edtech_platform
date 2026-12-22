package vacademy.io.admin_core_service.features.chapter.service;

import vacademy.io.admin_core_service.features.content_scope.service.ContentScopeGuard;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.chapter.dto.ChapterDTO;
import vacademy.io.admin_core_service.features.chapter.dto.UpdateChapterOrderDTO;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.entity.ChapterPackageSessionMapping;
import vacademy.io.admin_core_service.features.chapter.enums.ChapterStatus;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService;
import vacademy.io.admin_core_service.features.module.entity.ModuleChapterMapping;
import vacademy.io.admin_core_service.features.module.entity.SubjectModuleMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.repository.ModuleRepository;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.slide.service.AssessmentSlideBatchRegistrationService;
import vacademy.io.admin_core_service.features.subject.service.SubjectService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.session.PackageSession;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChapterService {

    private final ChapterRepository chapterRepository;
    private final ModuleRepository moduleRepository;
    private final PackageSessionRepository packageSessionRepository;
    private final ChapterPackageSessionMappingRepository chapterPackageSessionMappingRepository;
    private final ModuleChapterMappingRepository moduleChapterMappingRepository;
    private final SubjectModuleMappingRepository subjectModuleMappingRepository;
    private final SubjectService subjectService;
    private final LearnerTrackingAsyncService learnerTrackingAsyncService;
    private final AssessmentSlideBatchRegistrationService assessmentSlideBatchRegistrationService;
    private final ContentScopeGuard contentScopeGuard;
    private final ChapterManager chapterManager;

    public ChapterDTO addChapter(ChapterDTO chapterDTO, String moduleId, String subjectId,
            String commaSeparatedPackageSessionIds, CustomUserDetails user) {
        validateRequest(chapterDTO, moduleId, commaSeparatedPackageSessionIds);
        // Branch lectures: a branch-scoped caller may link a new chapter only to their own batches.
        contentScopeGuard.requireChapterCreate(user, commaSeparatedPackageSessionIds);

        // Chapter-hidden courses (course_depth < 3: depth 2) must carry EXACTLY
        // ONE chapter per module. Reuse it instead of creating a second one — a
        // 2nd chapter on such a batch surfaces as duplicate "Add Slide" buttons
        // and breaks slide drag. For depth >= 3 the chapter level is visible and
        // multiple chapters are legitimate, so this is skipped.
        ChapterDTO reusedChapter = reuseSingleChapterForHiddenLevel(moduleId,
                commaSeparatedPackageSessionIds, chapterDTO);
        if (reusedChapter != null) {
            return reusedChapter;
        }

        Chapter chapter = saveChapter(chapterDTO);
        SubjectModuleMapping subjectModuleMapping = findSubjectModuleMappingWithFallback(moduleId, subjectId);
        // Get the resolved subjectId from the mapping if not provided
        String resolvedSubjectId = subjectId != null && !subjectId.trim().isEmpty()
                ? subjectId
                : subjectModuleMapping.getSubject().getId();
        List<Module> modules = null;
        chapterDTO.setId(chapter.getId());
        chapterDTO.setStatus(ChapterStatus.ACTIVE.name());
        modules = subjectService.processSubjectsAndModules(
                Arrays.stream(getPackageSessionIds(commaSeparatedPackageSessionIds)).toList(),
                subjectModuleMapping.getSubject(), subjectModuleMapping.getModule());
        processPackageSessionMappings(chapter, commaSeparatedPackageSessionIds, chapterDTO.getChapterOrder());
        List<ModuleChapterMapping> moduleChapterMappings = new ArrayList<>();
        // Batches that share one module resolve to the same module more than once;
        // link the chapter to each distinct module a single time.
        Set<String> linkedModuleIds = new HashSet<>();
        for (Module module : modules) {
            if (module != null && linkedModuleIds.add(module.getId())) {
                moduleChapterMappings.add(new ModuleChapterMapping(chapter, module));
            }
        }
        moduleChapterMappingRepository.saveAll(moduleChapterMappings);
        String[] packageSessionIds = getPackageSessionIds(commaSeparatedPackageSessionIds);
        for (String packageSessionId : packageSessionIds) {
            learnerTrackingAsyncService.updateLearnerOperationsForBatch("CHAPTER", null, null, chapter.getId(),
                    moduleId, resolvedSubjectId, packageSessionId);
        }
        return chapterDTO;
    }

    private Module fetchModuleById(String moduleId) {
        return moduleRepository.findById(moduleId)
                .orElseThrow(() -> new VacademyException("Module not found"));
    }

    private Chapter saveChapter(ChapterDTO chapterDTO) {
        return chapterRepository.save(new Chapter(chapterDTO));
    }

    /**
     * For chapter-hidden courses (course_depth < 3: depth 2) the module must
     * carry exactly one chapter. If any target batch is such a course and its
     * module already has a chapter, return that existing chapter instead of
     * creating a duplicate. Returns null when no reuse applies — the normal
     * create path then runs unchanged.
     */
    private ChapterDTO reuseSingleChapterForHiddenLevel(String moduleId,
            String commaSeparatedPackageSessionIds, ChapterDTO chapterDTO) {
        for (String packageSessionId : getPackageSessionIds(commaSeparatedPackageSessionIds)) {
            PackageSession ps = packageSessionRepository.findById(packageSessionId).orElse(null);
            if (ps == null || !hidesChapterLevel(ps)) {
                continue;
            }
            Optional<Chapter> existing = moduleChapterMappingRepository
                    .findChaptersByModuleIdAndStatusNotDeleted(moduleId, packageSessionId)
                    .stream().findFirst();
            if (existing.isPresent()) {
                chapterDTO.setId(existing.get().getId());
                chapterDTO.setStatus(existing.get().getStatus());
                return chapterDTO;
            }
        }
        return null;
    }

    /**
     * True when the batch's course structure hides the CHAPTER level — course
     * depth < 3 (depth 2) — so each module must carry exactly one chapter.
     * (Depth >= 3 shows the chapter level and allows many chapters.)
     */
    private boolean hidesChapterLevel(PackageSession packageSession) {
        if (packageSession == null || packageSession.getPackageEntity() == null) {
            return false;
        }
        Integer depth = packageSession.getPackageEntity().getCourseDepth();
        return depth != null && depth < 3;
    }

    private void processChapterModuleMapping(Chapter chapter, List<Module> modules) {
        List<ModuleChapterMapping> newMappings = new ArrayList<>();

        for (Module module : modules) {
            boolean exists = moduleChapterMappingRepository.existsByChapterIdAndModuleId(chapter.getId(),
                    module.getId());
            if (!exists) {
                newMappings.add(new ModuleChapterMapping(chapter, module));
            }
        }

        if (!newMappings.isEmpty()) {
            moduleChapterMappingRepository.saveAll(newMappings);
        }
    }

    private void processPackageSessionMappings(Chapter chapter, String commaSeparatedPackageSessionIds,
            Integer chapterOrder) {
        String[] packageSessionIds = getPackageSessionIds(commaSeparatedPackageSessionIds);
        for (String packageSessionId : packageSessionIds) {
            PackageSession packageSession = fetchPackageSessionById(packageSessionId);
            saveChapterPackageSessionMapping(chapter, packageSession, chapterOrder);
        }
    }

    private PackageSession fetchPackageSessionById(String packageSessionId) {
        return packageSessionRepository.findById(packageSessionId)
                .orElseThrow(() -> new VacademyException("Package Session not found"));
    }

    private void saveChapterPackageSessionMapping(Chapter chapter, PackageSession packageSession,
            Integer chapterOrder) {
        if (chapterOrder == null) {
            Integer maxOrder = chapterPackageSessionMappingRepository
                    .findMaxChapterOrderByPackageSessionId(packageSession.getId());
            chapterOrder = (maxOrder == null) ? 1 : maxOrder + 1;
        }
        chapterPackageSessionMappingRepository
                .save(new ChapterPackageSessionMapping(chapter, packageSession, chapterOrder));
    }

    /**
     * Finds SubjectModuleMapping with fallback logic.
     * If subjectId is provided, uses the precise lookup by moduleId and subjectId.
     * If subjectId is null/empty, falls back to finding by moduleId only and
     * ensures unique result.
     */
    private SubjectModuleMapping findSubjectModuleMappingWithFallback(String moduleId, String subjectId) {
        if (subjectId != null && !subjectId.trim().isEmpty()) {
            // Precise lookup when subjectId is provided
            return subjectModuleMappingRepository.findByModuleIdAndSubjectId(moduleId, subjectId)
                    .orElseThrow(() -> new VacademyException("SubjectModuleMapping not found for moduleId: " + moduleId
                            + " and subjectId: " + subjectId));
        } else {
            // Fallback: find by moduleId only
            List<SubjectModuleMapping> mappings = subjectModuleMappingRepository.findAllByModuleId(moduleId);
            if (mappings.isEmpty()) {
                throw new VacademyException("SubjectModuleMapping not found for moduleId: " + moduleId);
            }
            if (mappings.size() > 1) {
                throw new VacademyException("Multiple SubjectModuleMappings found for moduleId: " + moduleId +
                        ". Please provide subjectId to resolve ambiguity. Found " + mappings.size() + " mappings.");
            }
            return mappings.get(0);
        }
    }

    private void validateRequest(ChapterDTO chapterDTO, String moduleId, String commaSeparatedPackageSessionIds) {
        if (chapterDTO == null) {
            throw new VacademyException("Chapter cannot be null");
        }
        if (moduleId == null) {
            throw new VacademyException("Module ID cannot be null");
        }
        if (commaSeparatedPackageSessionIds == null) {
            throw new VacademyException("Package session IDs cannot be null");
        }
        if (chapterDTO.getChapterName() == null) {
            throw new VacademyException("Chapter name cannot be null");
        }
    }

    @Transactional
    public String updateChapter(String chapterId, String moduleId, String subjectId, ChapterDTO chapterDTO,
            String commaSeparatedPackageSessionIds, CustomUserDetails user) {
        // Validate chapter ID
        if (chapterId == null) {
            throw new VacademyException("Chapter ID cannot be null");
        }
        // Branch lectures: only an own chapter, and only onto the caller's own batches.
        contentScopeGuard.requireChapterWrite(user, chapterId, commaSeparatedPackageSessionIds);

        // Find the chapter by ID
        Optional<Chapter> optionalChapter = chapterRepository.findById(chapterId);
        if (optionalChapter.isEmpty()) {
            throw new VacademyException("Chapter not found");
        }
        Chapter chapter = optionalChapter.get();

        // Update chapter details
        updateChapterDetails(chapterDTO, chapter);

        // Save the updated chapter
        chapterRepository.save(chapter);

        SubjectModuleMapping subjectModuleMapping = findSubjectModuleMappingWithFallback(moduleId, subjectId);

        List<Module> modules = subjectService.processSubjectsAndModules(
                Arrays.stream(getPackageSessionIds(commaSeparatedPackageSessionIds)).toList(),
                subjectModuleMapping.getSubject(), subjectModuleMapping.getModule());
        processChapterModuleMapping(chapter, modules);

        // Update the chapter-package session mappings
        updateChapterPackageSessionMapping(chapter, commaSeparatedPackageSessionIds, chapterDTO.getChapterOrder());

        return "Chapter updated successfully";
    }

    @Transactional
    private void updateChapterPackageSessionMapping(Chapter chapter, String commaSeparatedPackageSessionIds,
            Integer chapterOrder) {
        // Parse the incoming comma-separated IDs into a Set
        Set<String> incomingIds = new HashSet<>(Arrays.asList(commaSeparatedPackageSessionIds.split(",")));
        incomingIds.removeIf(id -> id == null || id.isBlank());

        // Fetch existing mappings from the database
        List<ChapterPackageSessionMapping> existingMappings = chapterPackageSessionMappingRepository
                .findByChapter(chapter);

        // -----------------------------------------------------------------
        // Scope the destructive part of this update to the SAME course as the
        // incoming package_sessions. When this chapter is shared with another
        // course (REFERENCE-mode copy), its mapping rows in that other course
        // must NOT be auto-soft-deleted just because they're missing from the
        // incoming list — the incoming list only describes what the calling
        // course wants. A user editing the chapter from course Y has no
        // authority to detach it from course X's batches.
        //
        // Pre-fix behaviour (when chapter was shared X+Y):
        //   existingIds = {X1, X2, Y1, Y2}, incomingIds = {Y1, Y2}
        //   idsToRemove = {X1, X2}  -> X's mappings silently deleted
        //
        // Post-fix behaviour:
        //   scopedExistingIds = {Y1, Y2} (only mappings under the calling
        //   course Y are eligible for prune); X's mappings stay intact.
        // -----------------------------------------------------------------
        Set<String> callingCourseIds = new HashSet<>();
        if (!incomingIds.isEmpty()) {
            List<PackageSession> incomingPackageSessions = packageSessionRepository.findAllById(incomingIds);
            for (PackageSession ps : incomingPackageSessions) {
                if (ps != null && ps.getPackageEntity() != null && ps.getPackageEntity().getId() != null) {
                    callingCourseIds.add(ps.getPackageEntity().getId());
                }
            }
        }

        // A DELETED row does not count as "already there": the chapter was taken out of
        // that batch, so saving it back must switch the row on again (below).
        Set<String> scopedExistingIds = existingMappings.stream()
                .filter(m -> !ChapterStatus.DELETED.name().equals(m.getStatus()))
                .filter(m -> {
                    PackageSession ps = m.getPackageSession();
                    if (ps == null || ps.getPackageEntity() == null) return false;
                    return callingCourseIds.contains(ps.getPackageEntity().getId());
                })
                .map(m -> m.getPackageSession().getId())
                .collect(Collectors.toSet());

        // Determine IDs to add and remove (within the scoped set only)
        Set<String> idsToAdd = new HashSet<>(incomingIds);
        idsToAdd.removeAll(scopedExistingIds);

        Set<String> idsToRemove = new HashSet<>(scopedExistingIds);
        idsToRemove.removeAll(incomingIds);

        // Add new mappings
        for (String packageSessionId : idsToAdd) {
            ChapterPackageSessionMapping removedMapping = existingMappings.stream()
                    .filter(mapping -> mapping.getPackageSession() != null
                            && packageSessionId.equals(mapping.getPackageSession().getId())
                            && ChapterStatus.DELETED.name().equals(mapping.getStatus()))
                    .findFirst()
                    .orElse(null);
            if (removedMapping != null) {
                removedMapping.setStatus(ChapterStatus.ACTIVE.name());
                chapterPackageSessionMappingRepository.save(removedMapping);
                continue;
            }
            PackageSession packageSession = packageSessionRepository.findById(packageSessionId)
                    .orElseThrow(() -> new IllegalArgumentException("Invalid PackageSession ID: " + packageSessionId));
            ChapterPackageSessionMapping newMapping = new ChapterPackageSessionMapping(chapter, packageSession,
                    chapterOrder);
            chapterPackageSessionMappingRepository.save(newMapping);
        }

        // Remove obsolete mappings (only within the calling course)
        for (String packageSessionId : idsToRemove) {
            ChapterPackageSessionMapping mappingToRemove = existingMappings.stream()
                    .filter(mapping -> mapping.getPackageSession().getId().equals(packageSessionId))
                    .filter(mapping -> !ChapterStatus.DELETED.name().equals(mapping.getStatus()))
                    .findFirst()
                    .orElse(null);

            if (mappingToRemove != null) {
                mappingToRemove.setStatus(ChapterStatus.DELETED.name());
                chapterPackageSessionMappingRepository.save(mappingToRemove);
            }
        }

        // Newly-added batches must also get the chapter's assessment slides
        // registered, otherwise learners there see the slide but the assessment
        // never shows up in their list.
        if (!idsToAdd.isEmpty()) {
            assessmentSlideBatchRegistrationService
                    .registerChapterAssessmentsToBatches(chapter.getId(), idsToAdd);
        }
    }

    public void updateChapterDetails(ChapterDTO chapterDTO, Chapter chapter) {
        if (chapterDTO.getChapterName() != null) {
            chapter.setChapterName(chapterDTO.getChapterName());
        }
        if (chapterDTO.getDescription() != null) {
            chapter.setDescription(chapterDTO.getDescription());
        }
        if (chapterDTO.getFileId() != null) {
            chapter.setFileId(chapterDTO.getFileId());
        }
    }

    private String[] getPackageSessionIds(String commaSeparatedPackageSessionIds) {
        return commaSeparatedPackageSessionIds.split(",");
    }

    @Transactional
    public String updateChapterOrder(List<UpdateChapterOrderDTO> updateChapterOrderDTOS, CustomUserDetails user) {
        // Validate if the list is empty or null
        if (updateChapterOrderDTOS == null || updateChapterOrderDTOS.isEmpty()) {
            throw new VacademyException("No chapter order updates provided");
        }

        // Validate and fetch chapter IDs and session IDs
        List<String> chapterIds = updateChapterOrderDTOS.stream()
                .map(UpdateChapterOrderDTO::getChapterId)
                .distinct()
                .collect(Collectors.toList());

        List<String> packageSessionIds = updateChapterOrderDTOS.stream()
                .map(UpdateChapterOrderDTO::getPackageSessionId)
                .distinct()
                .collect(Collectors.toList());

        // Branch lectures: only own chapters, in the caller's own batches.
        contentScopeGuard.requireChapterWrite(user, chapterIds, packageSessionIds);

        // Fetch all mappings in a single query (batch query)
        List<ChapterPackageSessionMapping> existingMappings = chapterPackageSessionMappingRepository
                .findByChapterIdInAndPackageSessionIdIn(chapterIds, packageSessionIds);

        // If no mappings found, throw an exception
        if (existingMappings.isEmpty()) {
            throw new VacademyException("No mappings found for the provided chapter and session IDs.");
        }

        // Create a map for fast lookup: chapterId + ":" + sessionId as key, and the
        // corresponding mapping as the value
        Map<String, ChapterPackageSessionMapping> mappingMap = existingMappings.stream()
                .collect(Collectors.toMap(
                        mapping -> mapping.getChapter().getId() + ":" + mapping.getPackageSession().getId(), // Key
                                                                                                             // format:
                                                                                                             // chapterId:sessionId
                        mapping -> mapping // Value is the mapping itself
                ));

        // Iterate over the DTOs and update the corresponding mappings
        for (UpdateChapterOrderDTO updateChapterOrderDTO : updateChapterOrderDTOS) {
            // Validate each DTO
            validateUpdateChapterOrderDTO(updateChapterOrderDTO);

            // Create the key for the lookup map based on chapterId and sessionId
            String key = updateChapterOrderDTO.getChapterId() + ":" + updateChapterOrderDTO.getPackageSessionId();

            // Find the mapping for the chapter and session using the pre-built map
            ChapterPackageSessionMapping mapping = mappingMap.get(key);
            if (mapping != null) {
                // Update the chapter order
                mapping.setChapterOrder(updateChapterOrderDTO.getChapterOrder());
            } else {
                throw new VacademyException(String.format(
                        "Mapping not found for Chapter ID: %s and Package Session ID: %s",
                        updateChapterOrderDTO.getChapterId(), updateChapterOrderDTO.getPackageSessionId()));
            }
        }

        // Perform a batch save for all updated mappings
        chapterPackageSessionMappingRepository.saveAll(existingMappings);

        // Return a success message
        return "Chapter order updated successfully";
    }

    private void validateUpdateChapterOrderDTO(UpdateChapterOrderDTO dto) {
        if (dto.getChapterId() == null || dto.getChapterId().isEmpty()) {
            throw new VacademyException("Chapter ID cannot be null or empty");
        }
        if (dto.getPackageSessionId() == null || dto.getPackageSessionId().isEmpty()) {
            throw new VacademyException("Package Session ID cannot be null or empty");
        }
        if (dto.getChapterOrder() == null || dto.getChapterOrder() < 0) {
            throw new VacademyException("Chapter order must be a non-negative number");
        }
    }

    public String deleteChapter(List<String> chapterIds, String moduleId, String subjectId, String packageSessionIds,
            CustomUserDetails user) {
        // Branch lectures: only own chapters, in the caller's own batches.
        contentScopeGuard.requireChapterWrite(user, chapterIds,
                Arrays.asList(getPackageSessionIds(packageSessionIds)));
        List<ChapterPackageSessionMapping> chapterPackageSessionMappings = chapterPackageSessionMappingRepository
                .findByChapterIdInAndPackageSessionIdIn(chapterIds,
                        Arrays.stream(getPackageSessionIds(packageSessionIds)).toList());
        List<ChapterPackageSessionMapping> deletedChapterPackageSessionMappings = new ArrayList<>();
        for (ChapterPackageSessionMapping chapterPackageSessionMapping : chapterPackageSessionMappings) {
            chapterPackageSessionMapping.setStatus(ChapterStatus.DELETED.name());
            deletedChapterPackageSessionMappings.add(chapterPackageSessionMapping);
        }
        chapterPackageSessionMappingRepository.saveAll(deletedChapterPackageSessionMappings);
        String[] packageSessionIdsArray = getPackageSessionIds(packageSessionIds);
        for (String packageSessionId : packageSessionIdsArray) {
            for (String chapterId : chapterIds) {
                learnerTrackingAsyncService.updateLearnerOperationsForBatch("CHAPTER", null, null, chapterId, moduleId,
                        subjectId, packageSessionId);
            }
        }
        return "Chapter deleted successfully";
    }

    public String copyChapter(String packageSessionId, String moduleId, String chapterId, CustomUserDetails user) {
        return copyChapter(packageSessionId, moduleId, chapterId, false, user);
    }

    /**
     * @param independent false: link the SAME chapter (and its slides) into the target, so
     *                    edits show in both places. true: copy it into new rows that can be
     *                    edited on their own.
     */
    public String copyChapter(String packageSessionId, String moduleId, String chapterId, boolean independent,
            CustomUserDetails user) {
        // Branch lectures: copying links the SAME chapter to another batch, so it must be an own
        // chapter and the target batch one of the caller's.
        contentScopeGuard.requireChapterWrite(user, List.of(chapterId), List.of(packageSessionId));
        PackageSession packageSession = packageSessionRepository.findById(packageSessionId)
                .orElseThrow(() -> new VacademyException("Package Session not found"));
        Chapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new VacademyException("Chapter not found"));
        Module module = moduleRepository.findById(moduleId)
                .orElseThrow(() -> new VacademyException("Module not found"));
        Integer maxOrder = chapterPackageSessionMappingRepository
                .findMaxChapterOrderByPackageSessionId(packageSessionId);
        Integer newOrder = (maxOrder == null) ? 1 : maxOrder + 1;
        if (independent) {
            chapterManager.copyChapterIndependently(chapter, module, packageSession, newOrder,
                    user != null ? user.getUserId() : null);
            return "Chapter copied successfully";
        }
        ModuleChapterMapping moduleChapterMapping = new ModuleChapterMapping(chapter, module);
        moduleChapterMappingRepository.save(moduleChapterMapping);

        ChapterPackageSessionMapping chapterPackageSessionMapping = new ChapterPackageSessionMapping(chapter,
                packageSession, newOrder);
        chapterPackageSessionMappingRepository.save(chapterPackageSessionMapping);
        // The chapter (with its shared slides) is now visible to a new batch.
        // Register any assessment slides it holds to that batch so the assessment
        // actually appears for those learners — not just the slide.
        assessmentSlideBatchRegistrationService
                .registerChapterAssessmentsToBatches(chapterId, List.of(packageSessionId));
        return "Chapter copied successfully";
    }

    public String moveChapter(String existingPackageSessionId,
            String oldModuleId,
            String oldSubjectId,
            String newPackageSessionId,
            String moduleId,
            String subjectId,
            String chapterId,
            CustomUserDetails user) {
        // Branch lectures: checked for both halves up front, so a refused move unlinks nothing.
        contentScopeGuard.requireChapterWrite(user, List.of(chapterId),
                Arrays.asList(existingPackageSessionId, newPackageSessionId));
        deleteChapter(List.of(chapterId), oldModuleId, oldSubjectId, existingPackageSessionId, user);
        copyChapter(newPackageSessionId, moduleId, chapterId, user);
        learnerTrackingAsyncService.updateLearnerOperationsForBatch("CHAPTER", null, null, chapterId, moduleId,
                subjectId, newPackageSessionId);
        return "Chapter moved successfully.";
    }

    @Transactional
    public String addRequestChapter(ChapterDTO chapterDTO, String moduleId, String commaSeparatedPackageSessionIds,
            CustomUserDetails user) {
        validateRequest(chapterDTO, moduleId, commaSeparatedPackageSessionIds);
        contentScopeGuard.requireChapterCreate(user, commaSeparatedPackageSessionIds);
        chapterDTO.setStatus(ChapterStatus.PENDING_APPROVAL.name());
        Chapter chapter = saveChapter(chapterDTO);
        Optional<SubjectModuleMapping> subjectModuleMapping = subjectModuleMappingRepository.findByModuleId(moduleId);
        List<Module> modules = null;
        chapterDTO.setId(chapter.getId());
        chapterDTO.setStatus(ChapterStatus.ACTIVE.name());
        modules = new ArrayList<>();
        modules.add(subjectModuleMapping.get().getModule());
        String[] packageSessionIds = getPackageSessionIds(commaSeparatedPackageSessionIds);
        for (String packageSessionId : packageSessionIds) {
            PackageSession packageSession = fetchPackageSessionById(packageSessionId);

            Integer order = chapterDTO.getChapterOrder();
            if (order == null) {
                Integer maxOrder = chapterPackageSessionMappingRepository
                        .findMaxChapterOrderByPackageSessionId(packageSessionId);
                order = (maxOrder == null) ? 1 : maxOrder + 1;
            }

            ChapterPackageSessionMapping chapterPackageSessionMapping = new ChapterPackageSessionMapping(chapter,
                    packageSession, order);
            chapterPackageSessionMapping.setStatus(ChapterStatus.PENDING_APPROVAL.name());
            chapterPackageSessionMappingRepository.save(chapterPackageSessionMapping);
        }
        processChapterModuleMapping(chapter, modules);
        return chapter.getId();
    }
}
