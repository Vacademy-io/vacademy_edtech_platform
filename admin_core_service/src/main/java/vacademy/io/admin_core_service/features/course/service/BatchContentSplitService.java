package vacademy.io.admin_core_service.features.course.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.chapter.entity.Chapter;
import vacademy.io.admin_core_service.features.chapter.repository.ChapterRepository;
import vacademy.io.admin_core_service.features.course.dto.CopyCourseContentResponse;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.BatchPlan;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterAction;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.ChapterActionKind;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.Index;
import vacademy.io.admin_core_service.features.course.service.SharedContentPlanner.Snapshot;
import vacademy.io.admin_core_service.features.module.entity.ModuleChapterMapping;
import vacademy.io.admin_core_service.features.module.entity.SubjectModuleMapping;
import vacademy.io.admin_core_service.features.module.repository.ModuleChapterMappingRepository;
import vacademy.io.admin_core_service.features.module.repository.ModuleRepository;
import vacademy.io.admin_core_service.features.module.repository.SubjectModuleMappingRepository;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.admin_core_service.features.subject.repository.SubjectRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.module.Module;
import vacademy.io.common.institute.entity.student.Subject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Copy-on-write for content that several batches share by reference.
 *
 * <ul>
 *   <li>{@link #makeChapterOwn}: one shared chapter becomes this batch's own copy (chapter + its
 *       slides; each slide is a new row whose source points at the same files / videos).</li>
 *   <li>{@link #makeBatchOwn}: every subject and chapter this batch shares becomes its own copy, so
 *       modules (which hang off the subject) stop being shared too.</li>
 *   <li>{@link #splitShared}: {@code makeBatchOwn} for every batch of an institute (optionally one
 *       course), with a dry run that writes nothing.</li>
 * </ul>
 *
 * <p>One batch (the keeper, see {@link SharedContentPlanner}) keeps the original rows. A batch
 * that gets copies is relinked in place (its subject_session / chapter_package_session_mapping row
 * now points at the copy, keeping its order), its teacher-subject assignments follow the subject,
 * and its learners' progress rows (learner_operation) are copied onto the new ids so completion
 * does not reset. Each batch is one transaction.
 */
@Service
@Slf4j
public class BatchContentSplitService {

    private static final List<String> DEAD_BATCH_STATUSES = List.of("DELETED", "INVITED");

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SubjectRepository subjectRepository;
    private final ModuleRepository moduleRepository;
    private final ChapterRepository chapterRepository;
    private final SubjectModuleMappingRepository subjectModuleMappingRepository;
    private final ModuleChapterMappingRepository moduleChapterMappingRepository;
    private final SlideRepository slideRepository;
    private final CourseContentCopyService copyService;

    public BatchContentSplitService(NamedParameterJdbcTemplate jdbc,
                                    PlatformTransactionManager transactionManager,
                                    SubjectRepository subjectRepository,
                                    ModuleRepository moduleRepository,
                                    ChapterRepository chapterRepository,
                                    SubjectModuleMappingRepository subjectModuleMappingRepository,
                                    ModuleChapterMappingRepository moduleChapterMappingRepository,
                                    SlideRepository slideRepository,
                                    CourseContentCopyService copyService) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.subjectRepository = subjectRepository;
        this.moduleRepository = moduleRepository;
        this.chapterRepository = chapterRepository;
        this.subjectModuleMappingRepository = subjectModuleMappingRepository;
        this.moduleChapterMappingRepository = moduleChapterMappingRepository;
        this.slideRepository = slideRepository;
        this.copyService = copyService;
    }

    // ---------------------------------------------------------------- results

    /** What a batch shares with others (for the course page / slide page notices). */
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SharingInfo(String packageSessionId,
                              int sharedSubjects,
                              int sharedChapters,
                              /** Other live batches that share at least one subject or chapter with this one. */
                              int otherBatches,
                              /** Set when a chapter was asked about: live batches linked to it (incl. this one). */
                              Integer chapterBatches,
                              /** Set when a chapter was asked about: the other batches' names. */
                              List<String> chapterOtherBatchNames) {
    }

    /** Result of a copy-on-write for one batch. */
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record BatchResult(String packageSessionId,
                              int subjectsCopied,
                              int modulesCopied,
                              int chaptersCopied,
                              int chaptersMoved,
                              int slidesCopied,
                              int learnersWithProgressCopied,
                              /** original chapter id -> this batch's chapter id (copies only). */
                              Map<String, String> chapterIds,
                              /** original slide id -> new slide id. */
                              Map<String, String> slideIds) {
    }

    /** Dry-run / run summary for one course. */
    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record CourseSummary(String courseId, String courseName, Integer courseDepth, int batches,
                                int batchesChanged, int subjectsToCopy, int modulesToCopy, int chaptersToCopy,
                                int chaptersToMove, int slidesToCopy, int learnersInChangedBatches) {
    }

    @com.fasterxml.jackson.databind.annotation.JsonNaming(com.fasterxml.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SplitReport(boolean dryRun, boolean includeSubjects, String instituteId, String courseId,
                              List<CourseSummary> courses, CourseSummary total, List<String> failedBatches) {
    }

    // ---------------------------------------------------------------- public operations

    public SharingInfo sharingInfo(String packageSessionId, String chapterId) {
        Snapshot snap = loadSnapshot(List.of(packageSessionId));
        Index idx = new Index(snap);
        Set<String> others = new HashSet<>();
        int sharedSubjects = 0;
        for (String s : idx.subjectsOfBatch.getOrDefault(packageSessionId, Set.of())) {
            Set<String> b = idx.subjectBatches(s);
            if (b.size() > 1) {
                sharedSubjects++;
                others.addAll(b);
            }
        }
        int sharedChapters = 0;
        for (String c : idx.chaptersOfBatch.getOrDefault(packageSessionId, Set.of())) {
            Set<String> b = idx.chapterBatches(c);
            if (b.size() > 1) {
                sharedChapters++;
                others.addAll(b);
            }
        }
        others.remove(packageSessionId);
        Integer chapterBatches = null;
        List<String> names = null;
        if (chapterId != null && !chapterId.isBlank()) {
            Set<String> b = idx.chapterBatches(chapterId);
            if (!b.contains(packageSessionId)) {
                // Not linked through the snapshot's modules (or a stale id): ask directly.
                b = new LinkedHashSet<>(jdbc.queryForList("""
                        SELECT DISTINCT c.package_session_id FROM chapter_package_session_mapping c
                        JOIN package_session ps ON ps.id = c.package_session_id
                        WHERE c.chapter_id = :chapterId AND c.status <> 'DELETED'
                          AND ps.status NOT IN (:dead)
                        """, new MapSqlParameterSource("chapterId", chapterId).addValue("dead", DEAD_BATCH_STATUSES),
                        String.class));
            }
            chapterBatches = b.size();
            Set<String> other = new LinkedHashSet<>(b);
            other.remove(packageSessionId);
            names = batchNames(other);
        }
        return new SharingInfo(packageSessionId, sharedSubjects, sharedChapters, others.size(), chapterBatches, names);
    }

    /** Chapter copy-on-write for one batch. No-op (empty result) when the chapter is not shared. */
    public BatchResult makeChapterOwn(String packageSessionId, String chapterId, String userId) {
        if (chapterId == null || chapterId.isBlank()) {
            throw new VacademyException("chapterId is required");
        }
        return tx.execute(status -> {
            Index idx = new Index(loadSnapshot(List.of(packageSessionId)));
            if (!idx.chaptersOfBatch.getOrDefault(packageSessionId, Set.of()).contains(chapterId)) {
                throw new VacademyException("This chapter is not in this batch");
            }
            BatchPlan plan = SharedContentPlanner.planBatch(idx, packageSessionId, false, chapterId);
            return execute(plan, userId);
        });
    }

    /** Subjects + chapters copy-on-write for one batch. */
    public BatchResult makeBatchOwn(String packageSessionId, String userId) {
        return tx.execute(status -> {
            Index idx = new Index(loadSnapshot(List.of(packageSessionId)));
            BatchPlan plan = SharedContentPlanner.planBatch(idx, packageSessionId, true, null);
            return execute(plan, userId);
        });
    }

    /**
     * Give every live batch of the institute (or of one course) its own copy of everything it
     * shares. {@code dryRun} plans from the current data and writes nothing.
     */
    public SplitReport splitShared(String instituteId, String courseId, boolean includeSubjects, boolean dryRun,
                                   String userId) {
        List<Map<String, Object>> batches = jdbc.queryForList("""
                SELECT ps.id, ps.package_id, p.package_name, p.course_depth
                FROM package_session ps
                JOIN package p ON p.id = ps.package_id
                JOIN package_institute pi ON pi.package_id = p.id
                WHERE pi.institute_id = :inst
                  AND (CAST(:course AS varchar) IS NULL OR p.id = :course)
                  AND ps.status NOT IN (:dead)
                  AND p.status <> 'DELETED'
                ORDER BY p.package_name, ps.id
                """, new MapSqlParameterSource("inst", instituteId).addValue("course", courseId)
                .addValue("dead", DEAD_BATCH_STATUSES));
        List<String> batchIds = batches.stream().map(r -> (String) r.get("id")).distinct().toList();
        Map<String, Integer> learners = learnerCounts(batchIds);
        Map<String, Integer> slideCounts = new HashMap<>();

        Index idx = new Index(loadSnapshot(batchIds));
        Map<String, BatchPlan> plans = new LinkedHashMap<>();
        for (String b : batchIds) {
            plans.put(b, SharedContentPlanner.planBatch(idx, b, includeSubjects, null));
        }
        Set<String> chaptersToCount = new HashSet<>();
        plans.values().forEach(p -> p.chapters().stream().filter(c -> c.kind() == ChapterActionKind.CLONE)
                .forEach(c -> chaptersToCount.add(c.chapterId())));
        slideCounts.putAll(slideCounts(chaptersToCount));

        List<String> failed = new ArrayList<>();
        if (!dryRun) {
            for (BatchPlan plan : plans.values()) {
                if (plan.isEmpty()) {
                    continue;
                }
                try {
                    // Re-plan inside the batch's own transaction from fresh data, so an earlier
                    // batch's changes (or a concurrent edit) are taken into account.
                    tx.execute(status -> execute(SharedContentPlanner.planBatch(
                            new Index(loadSnapshot(List.of(plan.batchId()))), plan.batchId(), includeSubjects, null),
                            userId));
                } catch (RuntimeException e) {
                    log.warn("split-shared: batch {} failed: {}", plan.batchId(), e.getMessage());
                    failed.add(plan.batchId());
                }
            }
        }

        Map<String, List<Map<String, Object>>> byCourse = new LinkedHashMap<>();
        for (Map<String, Object> r : batches) {
            byCourse.computeIfAbsent((String) r.get("package_id"), k -> new ArrayList<>()).add(r);
        }
        List<CourseSummary> summaries = new ArrayList<>();
        int[] t = new int[9];
        for (var e : byCourse.entrySet()) {
            Map<String, Object> first = e.getValue().get(0);
            int changed = 0, subj = 0, mods = 0, chClone = 0, chMove = 0, slides = 0, lrn = 0;
            Set<String> seen = new HashSet<>();
            for (Map<String, Object> r : e.getValue()) {
                String b = (String) r.get("id");
                if (!seen.add(b)) {
                    continue;
                }
                BatchPlan p = plans.get(b);
                if (p == null || p.isEmpty()) {
                    continue;
                }
                changed++;
                subj += p.subjectsToClone().size();
                mods += p.modulesToClone().size();
                chClone += (int) p.chaptersToClone();
                chMove += (int) p.chaptersToMove();
                for (ChapterAction a : p.chapters()) {
                    if (a.kind() == ChapterActionKind.CLONE) {
                        slides += slideCounts.getOrDefault(a.chapterId(), 0);
                    }
                }
                lrn += learners.getOrDefault(b, 0);
            }
            summaries.add(new CourseSummary(e.getKey(), (String) first.get("package_name"),
                    first.get("course_depth") == null ? null : ((Number) first.get("course_depth")).intValue(),
                    seen.size(), changed, subj, mods, chClone, chMove, slides, lrn));
            t[0] += seen.size();
            t[1] += changed;
            t[2] += subj;
            t[3] += mods;
            t[4] += chClone;
            t[5] += chMove;
            t[6] += slides;
            t[7] += lrn;
        }
        CourseSummary total = new CourseSummary(null, "TOTAL", null, t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7]);
        return new SplitReport(dryRun, includeSubjects, instituteId, courseId, summaries, total, failed);
    }

    // ---------------------------------------------------------------- execution

    BatchResult execute(BatchPlan plan, String userId) {
        String ps = plan.batchId();
        Map<String, String> subjectMap = new LinkedHashMap<>();
        Map<String, String> moduleMap = new LinkedHashMap<>();
        Map<String, String> chapterMap = new LinkedHashMap<>();
        Map<String, String> slideMap = new LinkedHashMap<>();
        CopyCourseContentResponse counter = CopyCourseContentResponse.builder().warnings(new ArrayList<>()).build();
        int moved = 0;

        // 1. Subjects (+ their modules) this batch gets its own copy of.
        for (String subjectId : plan.subjectsToClone()) {
            Subject src = subjectRepository.findById(subjectId)
                    .orElseThrow(() -> new VacademyException("Subject not found: " + subjectId));
            // Flushed: the JDBC relink below must see the new row (FK).
            Subject copy = subjectRepository.saveAndFlush(copyService.cloneSubjectEntity(src, userId));
            subjectMap.put(subjectId, copy.getId());
            MapSqlParameterSource p = new MapSqlParameterSource("old", subjectId).addValue("new", copy.getId())
                    .addValue("ps", ps);
            jdbc.update("UPDATE subject_session SET subject_id = :new, updated_at = now() "
                    + "WHERE subject_id = :old AND session_id = :ps", p);
            jdbc.update("UPDATE faculty_subject_package_session_mapping SET subject_id = :new, updated_at = now() "
                    + "WHERE subject_id = :old AND package_session_id = :ps", p);
        }
        for (Map.Entry<String, String> e : plan.modulesToClone().entrySet()) {
            String moduleId = e.getKey();
            String newSubjectId = subjectMap.get(e.getValue());
            Module src = moduleRepository.findById(moduleId)
                    .orElseThrow(() -> new VacademyException("Module not found: " + moduleId));
            Module copy = moduleRepository.saveAndFlush(copyService.cloneModuleEntity(src, userId));
            moduleMap.put(moduleId, copy.getId());
            Integer order = jdbc.query("SELECT module_order FROM subject_module_mapping WHERE subject_id = :s "
                            + "AND module_id = :m LIMIT 1",
                    new MapSqlParameterSource("s", e.getValue()).addValue("m", moduleId),
                    rs -> rs.next() ? (Integer) rs.getObject(1) : null);
            Subject newSubject = subjectRepository.getReferenceById(newSubjectId);
            subjectModuleMappingRepository.save(new SubjectModuleMapping(newSubject, copy, order));
        }

        // 2. Chapters.
        for (ChapterAction a : plan.chapters()) {
            String targetModuleId = a.moduleId() == null ? null : moduleMap.getOrDefault(a.moduleId(), a.moduleId());
            if (a.kind() == ChapterActionKind.MOVE) {
                if (a.moduleId() != null && moduleMap.containsKey(a.moduleId())) {
                    moved += jdbc.update("UPDATE module_chapter_mapping SET module_id = :new, updated_at = now() "
                                    + "WHERE chapter_id = :c AND module_id = :old",
                            new MapSqlParameterSource("new", targetModuleId).addValue("c", a.chapterId())
                                    .addValue("old", a.moduleId())) > 0 ? 1 : 0;
                }
                continue;
            }
            Chapter src = chapterRepository.findById(a.chapterId())
                    .orElseThrow(() -> new VacademyException("Chapter not found: " + a.chapterId()));
            Chapter copy = chapterRepository.saveAndFlush(copyService.cloneChapterEntity(src, userId));
            chapterMap.put(src.getId(), copy.getId());
            if (targetModuleId != null) {
                moduleChapterMappingRepository.save(new ModuleChapterMapping(copy,
                        moduleRepository.getReferenceById(targetModuleId)));
            }
            int relinked = jdbc.update("UPDATE chapter_package_session_mapping SET chapter_id = :new, updated_at = now() "
                            + "WHERE chapter_id = :old AND package_session_id = :ps AND status <> 'DELETED'",
                    new MapSqlParameterSource("new", copy.getId()).addValue("old", src.getId()).addValue("ps", ps));
            if (relinked == 0) {
                throw new VacademyException("Chapter " + src.getId() + " is no longer in batch " + ps);
            }
            copyService.cloneSlidesOfChapter(src, copy, userId, slideMap, counter);
            counter.incrementChapters();
        }

        // 3. Drip rules on the copies: point ids inside the copied set at the copies; ids outside
        //    it (other chapters / slides of this batch) are left as they are.
        rewriteDripIds(chapterMap, slideMap);

        // 4. Learners of this batch keep their progress on the copies.
        int learnersCopied = copyProgress(ps, subjectMap, moduleMap, chapterMap, slideMap);

        log.info("batch-own {}: subjects {}, modules {}, chapters {} (+{} moved), slides {}", ps,
                subjectMap.size(), moduleMap.size(), chapterMap.size(), moved, slideMap.size());
        return new BatchResult(ps, subjectMap.size(), moduleMap.size(), chapterMap.size(), moved,
                slideMap.size(), learnersCopied, chapterMap, slideMap);
    }

    private void rewriteDripIds(Map<String, String> chapterMap, Map<String, String> slideMap) {
        if (chapterMap.isEmpty() && slideMap.isEmpty()) {
            return;
        }
        Map<String, String> all = new HashMap<>(chapterMap);
        all.putAll(slideMap);
        List<Chapter> dirtyChapters = new ArrayList<>();
        for (Chapter c : chapterRepository.findAllById(chapterMap.values())) {
            String json = replaceIds(c.getDripConditionJson(), all);
            if (json != null && !json.equals(c.getDripConditionJson())) {
                c.setDripConditionJson(json);
                dirtyChapters.add(c);
            }
        }
        chapterRepository.saveAll(dirtyChapters);
        List<Slide> dirtySlides = new ArrayList<>();
        for (Slide s : slideRepository.findAllById(slideMap.values())) {
            String json = replaceIds(s.getDripConditionJson(), all);
            if (json != null && !json.equals(s.getDripConditionJson())) {
                s.setDripConditionJson(json);
                dirtySlides.add(s);
            }
        }
        slideRepository.saveAll(dirtySlides);
    }

    static String replaceIds(String json, Map<String, String> ids) {
        if (json == null || json.isBlank() || ids.isEmpty()) {
            return json;
        }
        String out = json;
        for (Map.Entry<String, String> e : ids.entrySet()) {
            out = out.replace("\"" + e.getKey() + "\"", "\"" + e.getValue() + "\"");
        }
        return out;
    }

    /** Copies this batch's learners' learner_operation rows onto the new ids. Returns learners touched. */
    private int copyProgress(String ps, Map<String, String> subjectMap, Map<String, String> moduleMap,
                             Map<String, String> chapterMap, Map<String, String> slideMap) {
        if (subjectMap.isEmpty() && moduleMap.isEmpty() && chapterMap.isEmpty() && slideMap.isEmpty()) {
            return 0;
        }
        Set<String> users = new HashSet<>();
        copyProgress(ps, "SUBJECT", subjectMap, users);
        copyProgress(ps, "MODULE", moduleMap, users);
        copyProgress(ps, "CHAPTER", chapterMap, users);
        copyProgress(ps, "SLIDE", slideMap, users);
        return users.size();
    }

    private void copyProgress(String ps, String source, Map<String, String> ids, Set<String> users) {
        for (Map.Entry<String, String> e : ids.entrySet()) {
            MapSqlParameterSource p = new MapSqlParameterSource("ps", ps).addValue("source", source)
                    .addValue("old", e.getKey()).addValue("new", e.getValue());
            users.addAll(jdbc.queryForList("""
                    INSERT INTO learner_operation (id, user_id, source, source_id, operation, value, created_at, updated_at)
                    SELECT gen_random_uuid()::text, lo.user_id, lo.source, :new, lo.operation, lo.value,
                           lo.created_at, lo.updated_at
                    FROM learner_operation lo
                    WHERE lo.source = :source AND lo.source_id = :old
                      AND lo.user_id IN (SELECT m.user_id FROM student_session_institute_group_mapping m
                                         WHERE m.package_session_id = :ps)
                    ON CONFLICT (user_id, source, source_id, operation) DO NOTHING
                    RETURNING user_id
                    """, p, String.class));
        }
    }

    // ---------------------------------------------------------------- loading

    /**
     * Everything reachable from {@code batchIds}: their subjects with ALL live batches linked to
     * those subjects, the subjects' modules, the modules' chapters, and ALL live batches linked to
     * those chapters (plus chapters linked to the batches directly).
     */
    Snapshot loadSnapshot(Collection<String> batchIds) {
        if (batchIds.isEmpty()) {
            return new Snapshot(List.of(), List.of(), List.of(), List.of());
        }
        MapSqlParameterSource p = new MapSqlParameterSource("batches", batchIds).addValue("dead", DEAD_BATCH_STATUSES);
        List<SharedContentPlanner.SubjectLink> subjectLinks = jdbc.query("""
                SELECT ss.subject_id, ss.session_id, ss.created_at
                FROM subject_session ss
                JOIN subject s ON s.id = ss.subject_id
                JOIN package_session ps ON ps.id = ss.session_id
                WHERE s.status <> 'DELETED' AND ps.status NOT IN (:dead)
                  AND ss.subject_id IN (SELECT ss2.subject_id FROM subject_session ss2 WHERE ss2.session_id IN (:batches))
                """, p, (rs, i) -> new SharedContentPlanner.SubjectLink(rs.getString(1), rs.getString(2),
                rs.getTimestamp(3)));
        Set<String> subjectIds = new HashSet<>();
        subjectLinks.forEach(l -> subjectIds.add(l.subjectId()));

        List<SharedContentPlanner.ModuleLink> moduleLinks = subjectIds.isEmpty() ? List.of() : jdbc.query("""
                SELECT smm.subject_id, smm.module_id, smm.module_order, m.parent_id
                FROM subject_module_mapping smm
                JOIN modules m ON m.id = smm.module_id
                WHERE m.status <> 'DELETED' AND smm.subject_id IN (:subjects)
                """, new MapSqlParameterSource("subjects", subjectIds), (rs, i) -> new SharedContentPlanner.ModuleLink(
                rs.getString(1), rs.getString(2), (Integer) rs.getObject(3), rs.getString(4)));
        Set<String> moduleIds = new HashSet<>();
        moduleLinks.forEach(m -> {
            moduleIds.add(m.moduleId());
            if (m.parentId() != null) {
                moduleIds.add(m.parentId());
            }
        });

        // Chapters: under those modules, or linked to the batches directly.
        MapSqlParameterSource cp = new MapSqlParameterSource("batches", batchIds).addValue("dead", DEAD_BATCH_STATUSES)
                .addValue("modules", moduleIds.isEmpty() ? List.of("__none__") : moduleIds);
        Set<String> chapterIds = new HashSet<>(jdbc.queryForList("""
                SELECT mcm.chapter_id FROM module_chapter_mapping mcm WHERE mcm.module_id IN (:modules)
                UNION
                SELECT c.chapter_id FROM chapter_package_session_mapping c
                WHERE c.package_session_id IN (:batches) AND c.status <> 'DELETED'
                """, cp, String.class));
        if (chapterIds.isEmpty()) {
            return new Snapshot(subjectLinks, moduleLinks, List.of(), List.of());
        }
        MapSqlParameterSource chp = new MapSqlParameterSource("chapters", chapterIds).addValue("dead", DEAD_BATCH_STATUSES);
        List<SharedContentPlanner.ChapterModule> chapterModules = jdbc.query("""
                SELECT mcm.chapter_id, mcm.module_id FROM module_chapter_mapping mcm
                WHERE mcm.chapter_id IN (:chapters) ORDER BY mcm.created_at, mcm.id
                """, chp, (rs, i) -> new SharedContentPlanner.ChapterModule(rs.getString(1), rs.getString(2)));

        // Closure: a chapter's keeper depends on the subjects of ALL its modules (adding a chapter
        // to several batches maps it under each batch's own module). Load those subjects and all
        // their batch links too, so every batch's snapshot decides the same keeper.
        Set<String> extraModules = new HashSet<>();
        chapterModules.forEach(cm -> {
            if (!moduleIds.contains(cm.moduleId())) {
                extraModules.add(cm.moduleId());
            }
        });
        if (!extraModules.isEmpty()) {
            Set<String> extraSubjects = new HashSet<>(jdbc.queryForList(
                    "SELECT DISTINCT smm.subject_id FROM subject_module_mapping smm WHERE smm.module_id IN (:modules)",
                    new MapSqlParameterSource("modules", extraModules), String.class));
            extraSubjects.removeAll(subjectIds);
            if (!extraSubjects.isEmpty()) {
                MapSqlParameterSource ep = new MapSqlParameterSource("subjects", extraSubjects)
                        .addValue("dead", DEAD_BATCH_STATUSES);
                subjectLinks = new ArrayList<>(subjectLinks);
                subjectLinks.addAll(jdbc.query("""
                        SELECT ss.subject_id, ss.session_id, ss.created_at
                        FROM subject_session ss
                        JOIN subject s ON s.id = ss.subject_id
                        JOIN package_session ps ON ps.id = ss.session_id
                        WHERE s.status <> 'DELETED' AND ps.status NOT IN (:dead) AND ss.subject_id IN (:subjects)
                        """, ep, (rs, i) -> new SharedContentPlanner.SubjectLink(rs.getString(1), rs.getString(2),
                        rs.getTimestamp(3))));
                moduleLinks = new ArrayList<>(moduleLinks);
                moduleLinks.addAll(jdbc.query("""
                        SELECT smm.subject_id, smm.module_id, smm.module_order, m.parent_id
                        FROM subject_module_mapping smm
                        JOIN modules m ON m.id = smm.module_id
                        WHERE m.status <> 'DELETED' AND smm.subject_id IN (:subjects)
                        """, ep, (rs, i) -> new SharedContentPlanner.ModuleLink(rs.getString(1), rs.getString(2),
                        (Integer) rs.getObject(3), rs.getString(4))));
            }
        }
        List<SharedContentPlanner.ChapterLink> chapterLinks = jdbc.query("""
                SELECT c.chapter_id, c.package_session_id, c.created_at
                FROM chapter_package_session_mapping c
                JOIN chapter ch ON ch.id = c.chapter_id
                JOIN package_session ps ON ps.id = c.package_session_id
                WHERE c.chapter_id IN (:chapters) AND c.status <> 'DELETED' AND ch.status <> 'DELETED'
                  AND ps.status NOT IN (:dead)
                """, chp, (rs, i) -> new SharedContentPlanner.ChapterLink(rs.getString(1), rs.getString(2),
                rs.getTimestamp(3)));
        return new Snapshot(subjectLinks, moduleLinks, chapterModules, chapterLinks);
    }

    private Map<String, Integer> slideCounts(Collection<String> chapterIds) {
        Map<String, Integer> out = new HashMap<>();
        if (chapterIds.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT cts.chapter_id, COUNT(*) FROM chapter_to_slides cts
                WHERE cts.chapter_id IN (:chapters) GROUP BY cts.chapter_id
                """, new MapSqlParameterSource("chapters", chapterIds),
                rs -> {
                    out.put(rs.getString(1), rs.getInt(2));
                });
        return out;
    }

    private Map<String, Integer> learnerCounts(Collection<String> batchIds) {
        Map<String, Integer> out = new HashMap<>();
        if (batchIds.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT m.package_session_id, COUNT(DISTINCT m.user_id) FROM student_session_institute_group_mapping m
                WHERE m.package_session_id IN (:batches) GROUP BY m.package_session_id
                """, new MapSqlParameterSource("batches", batchIds),
                rs -> {
                    out.put(rs.getString(1), rs.getInt(2));
                });
        return out;
    }

    private List<String> batchNames(Collection<String> batchIds) {
        if (batchIds.isEmpty()) {
            return List.of();
        }
        return jdbc.queryForList("""
                SELECT COALESCE(NULLIF(TRIM(ps.name), ''), l.level_name || ' · ' || s.session_name)
                FROM package_session ps
                LEFT JOIN level l ON l.id = ps.level_id
                LEFT JOIN session s ON s.id = ps.session_id
                WHERE ps.id IN (:ids) ORDER BY 1 LIMIT 50
                """, new MapSqlParameterSource("ids", batchIds), String.class);
    }
}
