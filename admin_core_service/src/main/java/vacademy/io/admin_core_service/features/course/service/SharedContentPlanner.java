package vacademy.io.admin_core_service.features.course.service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure planning for "give a batch its own copy of content it shares with other batches".
 *
 * <p>Content is shared by reference: a subject is linked to batches through subject_session,
 * modules hang off the subject (no batch column), chapters are linked to batches through
 * chapter_package_session_mapping and slides hang off the chapter (no batch column). So a module
 * added to a shared subject, or a slide added to a shared chapter, shows in every batch that
 * shares it.
 *
 * <p>For each shared subject / chapter one batch -- the KEEPER -- keeps the original rows (and
 * with them its learners' progress ids); every other batch gets its own copy. The keeper is the
 * batch with the earliest link (then the smallest id), so the choice is stable: detaching other
 * batches never changes it, and a re-run after an interruption plans the same thing. A chapter's
 * keeper is preferably its subject's keeper, so the common case (one subject + its chapters shared
 * by many batches) leaves the keeper batch completely untouched.
 *
 * <p>No I/O here: the service loads a {@link Snapshot} and executes the {@link BatchPlan}s.
 */
final class SharedContentPlanner {

    private SharedContentPlanner() {
    }

    /** A live batch linked to a subject (subject_session). */
    record SubjectLink(String subjectId, String batchId, Timestamp createdAt) {
    }

    /** A non-deleted module under a subject (subject_module_mapping). */
    record ModuleLink(String subjectId, String moduleId, Integer order, String parentId) {
    }

    /** A chapter under a module (module_chapter_mapping). */
    record ChapterModule(String chapterId, String moduleId) {
    }

    /** A live batch linked to a chapter (chapter_package_session_mapping, not deleted). */
    record ChapterLink(String chapterId, String batchId, Timestamp createdAt) {
    }

    record Snapshot(List<SubjectLink> subjectLinks, List<ModuleLink> moduleLinks,
                    List<ChapterModule> chapterModules, List<ChapterLink> chapterLinks) {
    }

    enum ChapterActionKind {
        /** Shared and this batch is not the keeper: clone chapter + slides, relink this batch. */
        CLONE,
        /** This batch keeps the chapter but gets its own subject: move the chapter under the copied module. */
        MOVE
    }

    /**
     * @param chapterId       the chapter
     * @param moduleId        the module it sits under in this batch's view (original id)
     * @param kind            clone or move
     */
    record ChapterAction(String chapterId, String moduleId, ChapterActionKind kind) {
    }

    /**
     * What one batch needs to own its content.
     *
     * @param subjectsToClone original subject ids this batch gets its own copy of
     * @param modulesToClone  original module id -> original subject id, for every module under a cloned subject
     * @param chapters        chapter actions, in a stable order
     */
    record BatchPlan(String batchId, List<String> subjectsToClone, LinkedHashMap<String, String> modulesToClone,
                     List<ChapterAction> chapters) {
        boolean isEmpty() {
            return subjectsToClone.isEmpty() && chapters.isEmpty();
        }

        long chaptersToClone() {
            return chapters.stream().filter(c -> c.kind() == ChapterActionKind.CLONE).count();
        }

        long chaptersToMove() {
            return chapters.stream().filter(c -> c.kind() == ChapterActionKind.MOVE).count();
        }
    }

    /** Indexes built once per snapshot. */
    static final class Index {
        final Map<String, List<SubjectLink>> subjectLinks = new HashMap<>();
        final Map<String, Set<String>> subjectsOfBatch = new HashMap<>();
        final Map<String, List<ModuleLink>> modulesOfSubject = new HashMap<>();
        final Map<String, Set<String>> subjectsOfModule = new HashMap<>();
        final Map<String, String> parentOfModule = new HashMap<>();
        final Map<String, List<String>> modulesOfChapter = new HashMap<>();
        final Map<String, List<ChapterLink>> chapterLinks = new HashMap<>();
        final Map<String, Set<String>> chaptersOfBatch = new HashMap<>();

        Index(Snapshot s) {
            for (SubjectLink l : s.subjectLinks()) {
                subjectLinks.computeIfAbsent(l.subjectId(), k -> new ArrayList<>()).add(l);
                subjectsOfBatch.computeIfAbsent(l.batchId(), k -> new LinkedHashSet<>()).add(l.subjectId());
            }
            for (ModuleLink m : s.moduleLinks()) {
                modulesOfSubject.computeIfAbsent(m.subjectId(), k -> new ArrayList<>()).add(m);
                subjectsOfModule.computeIfAbsent(m.moduleId(), k -> new LinkedHashSet<>()).add(m.subjectId());
                if (m.parentId() != null) {
                    parentOfModule.put(m.moduleId(), m.parentId());
                }
            }
            modulesOfSubject.values().forEach(list -> list.sort(Comparator
                    .comparing(ModuleLink::order, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(ModuleLink::moduleId)));
            for (ChapterModule cm : s.chapterModules()) {
                modulesOfChapter.computeIfAbsent(cm.chapterId(), k -> new ArrayList<>()).add(cm.moduleId());
            }
            for (ChapterLink l : s.chapterLinks()) {
                chapterLinks.computeIfAbsent(l.chapterId(), k -> new ArrayList<>()).add(l);
                chaptersOfBatch.computeIfAbsent(l.batchId(), k -> new LinkedHashSet<>()).add(l.chapterId());
            }
        }

        String subjectKeeper(String subjectId) {
            return keeper(subjectLinks.get(subjectId), SubjectLink::batchId, SubjectLink::createdAt);
        }

        int subjectSharers(String subjectId) {
            return distinctBatches(subjectLinks.get(subjectId), SubjectLink::batchId).size();
        }

        int chapterSharers(String chapterId) {
            return distinctBatches(chapterLinks.get(chapterId), ChapterLink::batchId).size();
        }

        Set<String> chapterBatches(String chapterId) {
            return distinctBatches(chapterLinks.get(chapterId), ChapterLink::batchId);
        }

        Set<String> subjectBatches(String subjectId) {
            return distinctBatches(subjectLinks.get(subjectId), SubjectLink::batchId);
        }

        /** The chapter's keeper: its subject's keeper when that batch has the chapter, else the earliest link. */
        String chapterKeeper(String chapterId) {
            List<ChapterLink> links = chapterLinks.get(chapterId);
            if (links == null || links.isEmpty()) {
                return null;
            }
            Set<String> linked = distinctBatches(links, ChapterLink::batchId);
            for (String moduleId : modulesOfChapter.getOrDefault(chapterId, List.of())) {
                for (String subjectId : subjectsOfModule.getOrDefault(moduleId, Set.of())) {
                    String k = subjectKeeper(subjectId);
                    if (k != null && linked.contains(k)) {
                        return k;
                    }
                }
            }
            return keeper(links, ChapterLink::batchId, ChapterLink::createdAt);
        }

        /**
         * The module (original id) the chapter sits under in this batch's view: one of the
         * chapter's modules whose subject the batch is linked to. A module moved earlier by an
         * interrupted run is resolved through its parent (the module it was copied from).
         */
        String moduleInBatch(String chapterId, String batchId) {
            Set<String> subjects = subjectsOfBatch.getOrDefault(batchId, Set.of());
            List<String> modules = modulesOfChapter.getOrDefault(chapterId, List.of());
            for (String moduleId : modules) {
                for (String subjectId : subjectsOfModule.getOrDefault(moduleId, Set.of())) {
                    if (subjects.contains(subjectId)) {
                        return moduleId;
                    }
                }
            }
            for (String moduleId : modules) {
                String parent = parentOfModule.get(moduleId);
                if (parent == null) {
                    continue;
                }
                for (String subjectId : subjectsOfModule.getOrDefault(parent, Set.of())) {
                    if (subjects.contains(subjectId)) {
                        return parent;
                    }
                }
            }
            return modules.isEmpty() ? null : modules.get(0);
        }

        /** The subject of {@code moduleId} that {@code batchId} is linked to, or null. */
        String subjectInBatch(String moduleId, String batchId) {
            Set<String> subjects = subjectsOfBatch.getOrDefault(batchId, Set.of());
            for (String subjectId : subjectsOfModule.getOrDefault(moduleId, Set.of())) {
                if (subjects.contains(subjectId)) {
                    return subjectId;
                }
            }
            return null;
        }
    }

    /**
     * The plan for one batch.
     *
     * @param includeSubjects also give the batch its own subjects (and their modules); without it
     *                        only shared chapters are copied
     * @param onlyChapterId   when set, plan just this chapter (chapter copy-on-write); subjects are
     *                        never cloned in that mode
     */
    static BatchPlan planBatch(Index idx, String batchId, boolean includeSubjects, String onlyChapterId) {
        List<String> subjectsToClone = new ArrayList<>();
        LinkedHashMap<String, String> modulesToClone = new LinkedHashMap<>();
        if (includeSubjects && onlyChapterId == null) {
            for (String subjectId : idx.subjectsOfBatch.getOrDefault(batchId, Set.of())) {
                if (idx.subjectSharers(subjectId) > 1 && !batchId.equals(idx.subjectKeeper(subjectId))) {
                    subjectsToClone.add(subjectId);
                    for (ModuleLink m : idx.modulesOfSubject.getOrDefault(subjectId, List.of())) {
                        modulesToClone.putIfAbsent(m.moduleId(), subjectId);
                    }
                }
            }
        }
        Set<String> clonedSubjects = new LinkedHashSet<>(subjectsToClone);

        List<String> chapterIds = new ArrayList<>(idx.chaptersOfBatch.getOrDefault(batchId, Set.of()));
        if (onlyChapterId != null) {
            chapterIds = chapterIds.contains(onlyChapterId) ? List.of(onlyChapterId) : List.of();
        }
        List<ChapterAction> actions = new ArrayList<>();
        for (String chapterId : chapterIds) {
            String moduleId = idx.moduleInBatch(chapterId, batchId);
            String subjectId = moduleId == null ? null : idx.subjectInBatch(moduleId, batchId);
            boolean subjectCloned = subjectId != null && clonedSubjects.contains(subjectId);
            boolean shared = idx.chapterSharers(chapterId) > 1;
            // An explicit "make a separate copy for this batch" always copies for the asking
            // batch, even when it would be the keeper in a full split.
            boolean keeper = onlyChapterId == null && batchId.equals(idx.chapterKeeper(chapterId));
            if (shared && !keeper) {
                actions.add(new ChapterAction(chapterId, moduleId, ChapterActionKind.CLONE));
            } else if (subjectCloned) {
                actions.add(new ChapterAction(chapterId, moduleId, ChapterActionKind.MOVE));
            }
        }
        return new BatchPlan(batchId, subjectsToClone, modulesToClone, actions);
    }

    private static <T> Set<String> distinctBatches(Collection<T> links, java.util.function.Function<T, String> batch) {
        Set<String> out = new LinkedHashSet<>();
        if (links != null) {
            for (T l : links) {
                out.add(batch.apply(l));
            }
        }
        return out;
    }

    private static <T> String keeper(List<T> links, java.util.function.Function<T, String> batch,
                                     java.util.function.Function<T, Timestamp> createdAt) {
        if (links == null || links.isEmpty()) {
            return null;
        }
        return links.stream()
                .min(Comparator.comparing(createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(batch))
                .map(batch)
                .orElse(null);
    }
}
