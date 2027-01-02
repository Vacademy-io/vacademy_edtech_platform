package vacademy.io.admin_core_service.features.syllabus.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.syllabus.service.SyllabusDtos.*;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;

/**
 * A course stage's syllabus: a tree of units (up to three levels) with portions on the lowest units.
 * One ACTIVE syllabus per course + level; every batch of that stage follows it.
 *
 * <p>Editing keeps history: a portion any batch has marked taught is archived, never deleted, and a
 * unit holding one is archived with it. A lowest unit with no portions gets one portion named after it,
 * because a portion is what a teacher marks.
 */
@Service
@RequiredArgsConstructor
public class SyllabusService {

    public static final List<String> PACINGS = List.of("WEEKS", "CLASSES");
    public static final List<String> COVERAGE_MODES = List.of("FROM_ATTENDANCE", "TEACHER_MARKS");
    static final int MAX_DEPTH = 3;
    static final int MAX_LENGTH = 520;

    private final NamedParameterJdbcTemplate jdbc;

    // ------------------------------------------------------------------ read

    /** The course's levels, each with its syllabus summary (null when it has none). */
    public List<Map<String, Object>> listForCourse(String instituteId, String packageId) {
        List<Map<String, Object>> levels = jdbc.queryForList("""
                SELECT l.id AS level_id, l.level_name,
                       COUNT(ps.id) FILTER (WHERE ps.status = 'ACTIVE') AS batches
                  FROM package_session ps
                  JOIN level l ON l.id = ps.level_id
                 WHERE ps.package_id = :packageId AND ps.status <> 'DELETED'
                 GROUP BY l.id, l.level_name
                 ORDER BY MIN(ps.created_at), l.level_name
                """, Map.of("packageId", packageId));
        Map<String, Map<String, Object>> byLevel = new HashMap<>();
        for (Map<String, Object> s : jdbc.queryForList("""
                SELECT s.id, s.level_id, s.name, s.pacing, s.coverage_mode, s.label_1, s.label_2, s.label_3,
                       (SELECT COUNT(*) FROM syllabus_unit u WHERE u.syllabus_id = s.id AND u.status = 'ACTIVE') AS units,
                       (SELECT COUNT(*) FROM syllabus_portion p JOIN syllabus_unit u ON u.id = p.unit_id
                         WHERE u.syllabus_id = s.id AND p.status = 'ACTIVE') AS portions,
                       (SELECT COALESCE(SUM(u.length), 0) FROM syllabus_unit u WHERE u.syllabus_id = s.id
                           AND u.status = 'ACTIVE' AND u.length IS NOT NULL) AS total_length,
                       (SELECT COUNT(*) FROM batch_plan bp WHERE bp.syllabus_id = s.id AND bp.status = 'ACTIVE') AS plans
                  FROM syllabus s
                 WHERE s.institute_id = :instituteId AND s.package_id = :packageId AND s.status = 'ACTIVE'
                """, Map.of("instituteId", instituteId, "packageId", packageId))) {
            byLevel.put((String) s.get("level_id"), s);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> l : levels) {
            Map<String, Object> row = new LinkedHashMap<>(l);
            row.put("syllabus", byLevel.get((String) l.get("level_id")));
            out.add(row);
        }
        return out;
    }

    public SyllabusView get(String instituteId, String syllabusId) {
        Map<String, Object> s = syllabusRow(instituteId, syllabusId);
        List<Map<String, Object>> units = jdbc.queryForList("""
                SELECT id, parent_id, depth, seq, title, length FROM syllabus_unit
                 WHERE syllabus_id = :id AND status = 'ACTIVE' ORDER BY depth, seq
                """, Map.of("id", syllabusId));
        List<Map<String, Object>> portions = jdbc.queryForList("""
                SELECT p.id, p.unit_id, p.seq, p.text,
                       (SELECT COUNT(*) FROM batch_portion_taught t WHERE t.portion_id = p.id) AS taught_batches
                  FROM syllabus_portion p JOIN syllabus_unit u ON u.id = p.unit_id
                 WHERE u.syllabus_id = :id AND p.status = 'ACTIVE' AND u.status = 'ACTIVE'
                 ORDER BY p.seq
                """, Map.of("id", syllabusId));
        Map<String, List<PortionNode>> portionsByUnit = new HashMap<>();
        for (Map<String, Object> p : portions) {
            portionsByUnit.computeIfAbsent((String) p.get("unit_id"), k -> new ArrayList<>())
                    .add(new PortionNode((String) p.get("id"), (String) p.get("text"),
                            ((Number) p.get("taught_batches")).intValue()));
        }
        Map<String, UnitNode> nodes = new LinkedHashMap<>();
        List<UnitNode> roots = new ArrayList<>();
        for (Map<String, Object> u : units) {
            UnitNode node = new UnitNode((String) u.get("id"), (String) u.get("title"),
                    u.get("length") == null ? null : ((Number) u.get("length")).intValue(), new ArrayList<>(),
                    portionsByUnit.getOrDefault((String) u.get("id"), new ArrayList<>()));
            nodes.put(node.id(), node);
            String parent = (String) u.get("parent_id");
            if (parent == null) roots.add(node);
            else if (nodes.containsKey(parent)) nodes.get(parent).children().add(node);
        }
        return new SyllabusView((String) s.get("id"), (String) s.get("package_id"), (String) s.get("level_id"),
                (String) s.get("name"), (String) s.get("pacing"), (String) s.get("coverage_mode"),
                List.of((String) s.get("label_1"), (String) s.get("label_2"), (String) s.get("label_3")),
                (String) s.get("alert_depth"), roots);
    }

    /** The ACTIVE syllabus of a course stage, or null. */
    public String activeSyllabusId(String packageId, String levelId) {
        List<String> ids = jdbc.queryForList("""
                SELECT id FROM syllabus WHERE package_id = :p AND level_id = :l AND status = 'ACTIVE'
                """, Map.of("p", packageId, "l", levelId == null ? "" : levelId), String.class);
        return ids.isEmpty() ? null : ids.get(0);
    }

    // ------------------------------------------------------------------ write

    @Transactional
    public String create(String instituteId, CreateRequest req, String userId, String defaultCoverage) {
        if (!StringUtils.hasText(req.packageId()) || !StringUtils.hasText(req.levelId())) {
            throw new VacademyException("Choose a course and a level");
        }
        requireLevelOfCourse(req.packageId(), req.levelId());
        if (activeSyllabusId(req.packageId(), req.levelId()) != null) {
            throw new VacademyException("This level already has a syllabus");
        }
        String id = UUID.randomUUID().toString();
        List<String> labels = labels(req.labels());
        jdbc.update("""
                INSERT INTO syllabus (id, institute_id, package_id, level_id, name, pacing, coverage_mode,
                                      label_1, label_2, label_3, alert_depth, created_by_user_id)
                VALUES (:id, :inst, :p, :l, :name, :pacing, :mode, :l1, :l2, :l3, :depth, :user)
                """, new MapSqlParameterSource("id", id).addValue("inst", instituteId).addValue("p", req.packageId())
                .addValue("l", req.levelId()).addValue("name", name(req.name()))
                .addValue("pacing", oneOf(req.pacing(), PACINGS, "WEEKS"))
                .addValue("mode", oneOf(req.coverageMode(), COVERAGE_MODES, defaultCoverage))
                .addValue("l1", labels.get(0)).addValue("l2", labels.get(1)).addValue("l3", labels.get(2))
                .addValue("depth", "ALL".equals(req.alertDepth()) ? "ALL" : "TOP").addValue("user", userId));
        return id;
    }

    /** Saves the settings and the whole tree. Items without an id are new; items left out are removed. */
    @Transactional
    public void save(String instituteId, String syllabusId, SaveRequest req) {
        syllabusRow(instituteId, syllabusId);
        List<String> labels = labels(req.labels());
        jdbc.update("""
                UPDATE syllabus SET name = :name, pacing = :pacing, coverage_mode = :mode, label_1 = :l1, label_2 = :l2,
                       label_3 = :l3, alert_depth = :depth, updated_at = now()
                 WHERE id = :id
                """, new MapSqlParameterSource("id", syllabusId).addValue("name", name(req.name()))
                .addValue("pacing", oneOf(req.pacing(), PACINGS, "WEEKS"))
                .addValue("mode", oneOf(req.coverageMode(), COVERAGE_MODES, "FROM_ATTENDANCE"))
                .addValue("l1", labels.get(0)).addValue("l2", labels.get(1)).addValue("l3", labels.get(2))
                .addValue("depth", "ALL".equals(req.alertDepth()) ? "ALL" : "TOP"));
        writeTree(syllabusId, req.units() == null ? List.of() : req.units());
    }

    /** Deletes a syllabus no batch has started a plan on. */
    @Transactional
    public void delete(String instituteId, String syllabusId) {
        syllabusRow(instituteId, syllabusId);
        Integer plans = jdbc.queryForObject("SELECT COUNT(*) FROM batch_plan WHERE syllabus_id = :id",
                Map.of("id", syllabusId), Integer.class);
        if (plans != null && plans > 0) {
            throw new VacademyException("Batches already follow this syllabus. Edit it instead of deleting it.");
        }
        hardDelete(syllabusId);
    }

    // ------------------------------------------------------------------ import and build

    /**
     * Sheet import for a course: rows of (level, unit path, length, portion). Dry run by default: says
     * what would be created per level and lists every row it cannot read; nothing is written unless
     * {@code dryRun} is false and there are no errors. A level's existing syllabus is replaced only
     * when no batch has marked anything in it.
     */
    @Transactional
    public ImportResult importSheet(String instituteId, String packageId, ImportRequest req, String userId,
                                    String defaultCoverage, boolean dryRun) {
        Map<String, String> levelIdByName = new HashMap<>();
        Map<String, String> levelNameById = new LinkedHashMap<>();
        for (Map<String, Object> l : jdbc.queryForList("""
                SELECT DISTINCT l.id, l.level_name FROM package_session ps JOIN level l ON l.id = ps.level_id
                 WHERE ps.package_id = :p AND ps.status <> 'DELETED'
                """, Map.of("p", packageId))) {
            levelIdByName.put(norm((String) l.get("level_name")), (String) l.get("id"));
            levelNameById.put((String) l.get("id"), (String) l.get("level_name"));
        }
        List<RowError> errors = new ArrayList<>();
        Map<String, List<UnitInput>> treeByLevel = new LinkedHashMap<>();
        Map<String, Map<String, UnitInput>> pathIndex = new HashMap<>();
        List<ImportRow> rows = req.rows() == null ? List.of() : req.rows();
        for (int i = 0; i < rows.size(); i++) {
            ImportRow row = rows.get(i);
            int rowNo = i + 2; // row 1 is the header
            String levelId = levelIdByName.get(norm(row.level()));
            if (levelId == null) {
                errors.add(new RowError(rowNo, "Level \"" + nz(row.level()) + "\" is not a level of this course"));
                continue;
            }
            List<String> parts = Arrays.stream(nz(row.path()).split(">")).map(String::trim).filter(s -> !s.isEmpty()).toList();
            if (parts.isEmpty()) {
                errors.add(new RowError(rowNo, "Unit path is empty"));
                continue;
            }
            if (parts.size() > MAX_DEPTH) {
                errors.add(new RowError(rowNo, "A unit path has at most " + MAX_DEPTH + " parts separated by >"));
                continue;
            }
            Integer length = null;
            if (StringUtils.hasText(row.length())) {
                try {
                    length = Integer.parseInt(row.length().trim());
                } catch (NumberFormatException e) {
                    length = -1;
                }
                if (length < 1 || length > MAX_LENGTH) {
                    errors.add(new RowError(rowNo, "Length must be a whole number from 1 to " + MAX_LENGTH));
                    continue;
                }
            }
            Map<String, UnitInput> index = pathIndex.computeIfAbsent(levelId, k -> new HashMap<>());
            List<UnitInput> siblings = treeByLevel.computeIfAbsent(levelId, k -> new ArrayList<>());
            UnitInput unit = null;
            String key = "";
            for (String part : parts) {
                key = key + ">" + norm(part);
                UnitInput found = index.get(key);
                if (found == null) {
                    found = new UnitInput(null, part, null, new ArrayList<>(), new ArrayList<>());
                    index.put(key, found);
                    siblings.add(found);
                }
                unit = found;
                siblings = found.children();
            }
            if (length != null) {
                if (unit.length() != null && !unit.length().equals(length)) {
                    errors.add(new RowError(rowNo, "\"" + parts.get(parts.size() - 1) + "\" already has length "
                            + unit.length()));
                    continue;
                }
                index.put(key, unit = withLength(unit, length, index, key, treeByLevel.get(levelId)));
            }
            if (StringUtils.hasText(row.portion())) {
                unit.portions().add(new PortionInput(null, row.portion().trim()));
            }
        }
        // A unit with portions or a length must be a lowest unit.
        for (Map.Entry<String, List<UnitInput>> e : treeByLevel.entrySet()) {
            checkLeaves(e.getValue(), errors);
        }

        List<LevelSummary> levels = new ArrayList<>();
        for (Map.Entry<String, List<UnitInput>> e : treeByLevel.entrySet()) {
            String existing = activeSyllabusId(packageId, e.getKey());
            boolean locked = existing != null && hasTaught(existing);
            if (locked) {
                errors.add(new RowError(0, "Level \"" + levelNameById.get(e.getKey())
                        + "\" already has a syllabus with taught portions. Edit it on the Syllabus tab instead."));
            }
            int[] counts = count(e.getValue());
            levels.add(new LevelSummary(e.getKey(), levelNameById.get(e.getKey()), counts[0], counts[1], counts[2],
                    counts[3], existing != null));
        }
        if (rows.isEmpty()) errors.add(new RowError(0, "The sheet has no rows"));
        errors.sort(Comparator.comparingInt(RowError::row));
        if (dryRun || !errors.isEmpty()) return new ImportResult(dryRun || !errors.isEmpty(), levels, errors, List.of());

        List<String> created = new ArrayList<>();
        for (Map.Entry<String, List<UnitInput>> e : treeByLevel.entrySet()) {
            String existing = activeSyllabusId(packageId, e.getKey());
            if (existing != null) {
                jdbc.update("UPDATE syllabus SET status = 'ARCHIVED', updated_at = now() WHERE id = :id",
                        Map.of("id", existing));
            }
            String name = req.name() != null && !req.name().isBlank() ? req.name()
                    : levelNameById.get(e.getKey());
            String id = create(instituteId, new CreateRequest(packageId, e.getKey(), name, req.pacing(),
                    req.coverageMode(), req.labels(), null), userId, defaultCoverage);
            writeTree(id, e.getValue());
            if (existing != null) {
                // Batches keep their start dates and breaks: their plans move to the new syllabus.
                Map<String, String> ids = Map.of("old", existing, "new", id);
                jdbc.update("DELETE FROM batch_plan_pin WHERE plan_id IN (SELECT id FROM batch_plan WHERE syllabus_id = :old)", ids);
                jdbc.update("UPDATE batch_plan SET syllabus_id = :new, updated_at = now() WHERE syllabus_id = :old", ids);
                hardDelete(existing);
            }
            created.add(id);
        }
        return new ImportResult(false, levels, List.of(), created);
    }

    /**
     * A syllabus from one batch's chapters: one unit per chapter (under its subject when the batch has
     * more than one subject), one portion per lesson, length 1 class each.
     */
    @Transactional
    public ImportResult fromChapters(String instituteId, String packageSessionId, String packageId, String levelId,
                                     String levelName, String userId, String defaultCoverage, boolean dryRun) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT sub.id AS subject_id, sub.subject_name, ch.id AS chapter_id, ch.chapter_name, sl.title AS slide_title
                  FROM chapter_package_session_mapping cpsm
                  JOIN chapter ch ON ch.id = cpsm.chapter_id
                  LEFT JOIN module_chapter_mapping mcm ON mcm.chapter_id = ch.id
                  LEFT JOIN subject_module_mapping smm ON smm.module_id = mcm.module_id
                  LEFT JOIN subject sub ON sub.id = smm.subject_id
                  LEFT JOIN subject_session ss ON ss.subject_id = sub.id AND ss.session_id = cpsm.package_session_id
                  LEFT JOIN chapter_to_slides cts ON cts.chapter_id = ch.id AND cts.status <> 'DELETED'
                  LEFT JOIN slide sl ON sl.id = cts.slide_id AND COALESCE(sl.status, '') <> 'DELETED'
                 WHERE cpsm.package_session_id = :ps AND cpsm.status <> 'DELETED'
                   AND COALESCE(ch.status, '') <> 'DELETED'
                 ORDER BY ss.subject_order NULLS LAST, sub.subject_name, smm.module_order NULLS LAST,
                          cpsm.chapter_order NULLS LAST, ch.chapter_name, cts.slide_order NULLS LAST
                """, Map.of("ps", packageSessionId));
        Map<String, String> subjects = new LinkedHashMap<>();
        Map<String, UnitInput> chapters = new LinkedHashMap<>();
        Map<String, String> subjectOf = new HashMap<>();
        for (Map<String, Object> r : rows) {
            String chapterId = (String) r.get("chapter_id");
            UnitInput chapter = chapters.computeIfAbsent(chapterId, k -> new UnitInput(null,
                    nz((String) r.get("chapter_name")).isBlank() ? "Chapter" : (String) r.get("chapter_name"), 1,
                    new ArrayList<>(), new ArrayList<>()));
            String subjectId = r.get("subject_id") == null ? "" : (String) r.get("subject_id");
            subjects.putIfAbsent(subjectId, nz((String) r.get("subject_name")).isBlank() ? "Subject"
                    : (String) r.get("subject_name"));
            subjectOf.putIfAbsent(chapterId, subjectId);
            String slide = (String) r.get("slide_title");
            if (StringUtils.hasText(slide) && chapter.portions().stream().noneMatch(p -> p.text().equals(slide.trim()))) {
                chapter.portions().add(new PortionInput(null, slide.trim()));
            }
        }
        List<UnitInput> tree = new ArrayList<>();
        List<String> labels;
        if (subjects.size() > 1) {
            Map<String, UnitInput> bySubject = new LinkedHashMap<>();
            subjects.forEach((id, name) -> bySubject.put(id, new UnitInput(null, name, null, new ArrayList<>(),
                    new ArrayList<>())));
            chapters.forEach((id, ch) -> bySubject.get(subjectOf.get(id)).children().add(ch));
            tree.addAll(bySubject.values());
            labels = List.of("Subject", "Chapter", "Topic");
        } else {
            tree.addAll(chapters.values());
            labels = List.of("Chapter", "Topic", "Point");
        }
        List<RowError> errors = new ArrayList<>();
        if (tree.isEmpty()) errors.add(new RowError(0, "This batch has no chapters yet"));
        String existing = activeSyllabusId(packageId, levelId);
        if (existing != null) {
            errors.add(new RowError(0, "This level already has a syllabus. Delete it first, or edit it."));
        }
        int[] counts = count(tree);
        List<LevelSummary> levels = List.of(new LevelSummary(levelId, levelName, counts[0], counts[1], counts[2],
                counts[3], existing != null));
        if (dryRun || !errors.isEmpty()) return new ImportResult(true, levels, errors, List.of());
        String id = create(instituteId, new CreateRequest(packageId, levelId, levelName, "CLASSES", null, labels, null),
                userId, defaultCoverage);
        writeTree(id, tree);
        return new ImportResult(false, levels, List.of(), List.of(id));
    }

    // ------------------------------------------------------------------ tree writing

    private void writeTree(String syllabusId, List<UnitInput> roots) {
        Set<String> knownUnits = new HashSet<>(jdbc.queryForList(
                "SELECT id FROM syllabus_unit WHERE syllabus_id = :id AND status = 'ACTIVE'", Map.of("id", syllabusId),
                String.class));
        Set<String> knownPortions = new HashSet<>(jdbc.queryForList("""
                SELECT p.id FROM syllabus_portion p JOIN syllabus_unit u ON u.id = p.unit_id
                 WHERE u.syllabus_id = :id AND p.status = 'ACTIVE'
                """, Map.of("id", syllabusId), String.class));
        Set<String> keptUnits = new HashSet<>();
        Set<String> keptPortions = new HashSet<>();
        writeUnits(syllabusId, null, 1, roots, knownUnits, knownPortions, keptUnits, keptPortions);

        Set<String> dropPortions = new HashSet<>(knownPortions);
        dropPortions.removeAll(keptPortions);
        Set<String> dropUnits = new HashSet<>(knownUnits);
        dropUnits.removeAll(keptUnits);
        if (!dropPortions.isEmpty()) {
            Set<String> taught = taughtAmong(dropPortions);
            if (!taught.isEmpty()) {
                jdbc.update("UPDATE syllabus_portion SET status = 'ARCHIVED', updated_at = now() WHERE id IN (:ids)",
                        Map.of("ids", taught));
            }
            Set<String> plain = new HashSet<>(dropPortions);
            plain.removeAll(taught);
            if (!plain.isEmpty()) jdbc.update("DELETE FROM syllabus_portion WHERE id IN (:ids)", Map.of("ids", plain));
        }
        if (!dropUnits.isEmpty()) {
            jdbc.update("DELETE FROM batch_plan_pin WHERE unit_id IN (:ids)", Map.of("ids", dropUnits));
            // Units still holding archived portions (or archived children) are archived; the rest go.
            Set<String> holding = new HashSet<>(jdbc.queryForList("""
                    SELECT DISTINCT unit_id FROM syllabus_portion WHERE unit_id IN (:ids)
                    """, Map.of("ids", dropUnits), String.class));
            Set<String> archive = new HashSet<>();
            for (String id : holding) archive.addAll(ancestorsAndSelf(id, dropUnits));
            if (!archive.isEmpty()) {
                jdbc.update("UPDATE syllabus_unit SET status = 'ARCHIVED', updated_at = now() WHERE id IN (:ids)",
                        Map.of("ids", archive));
            }
            Set<String> delete = new HashSet<>(dropUnits);
            delete.removeAll(archive);
            // Children first: repeat while something can go.
            while (!delete.isEmpty()) {
                List<String> leaves = jdbc.queryForList("""
                        SELECT id FROM syllabus_unit u WHERE u.id IN (:ids)
                           AND NOT EXISTS (SELECT 1 FROM syllabus_unit c WHERE c.parent_id = u.id)
                        """, Map.of("ids", delete), String.class);
                if (leaves.isEmpty()) {
                    jdbc.update("UPDATE syllabus_unit SET status = 'ARCHIVED', updated_at = now() WHERE id IN (:ids)",
                            Map.of("ids", delete));
                    break;
                }
                jdbc.update("DELETE FROM syllabus_unit WHERE id IN (:ids)", Map.of("ids", leaves));
                leaves.forEach(delete::remove);
            }
        }
    }

    private void writeUnits(String syllabusId, String parentId, int depth, List<UnitInput> units, Set<String> knownUnits,
                            Set<String> knownPortions, Set<String> keptUnits, Set<String> keptPortions) {
        if (depth > MAX_DEPTH && !units.isEmpty()) {
            throw new VacademyException("A syllabus has at most " + MAX_DEPTH + " levels of units");
        }
        int seq = 0;
        for (UnitInput unit : units) {
            seq++;
            boolean leaf = unit.children() == null || unit.children().isEmpty();
            String title = nz(unit.title()).trim();
            if (title.isEmpty()) throw new VacademyException("Every unit needs a name");
            if (title.length() > 500) title = title.substring(0, 500);
            Integer length = leaf ? Math.max(1, Math.min(MAX_LENGTH, unit.length() == null ? 1 : unit.length())) : null;
            String id = unit.id() != null && knownUnits.contains(unit.id()) ? unit.id() : null;
            MapSqlParameterSource p = new MapSqlParameterSource("syllabus", syllabusId).addValue("parent", parentId)
                    .addValue("depth", depth).addValue("seq", seq).addValue("title", title).addValue("length", length);
            if (id == null) {
                id = UUID.randomUUID().toString();
                jdbc.update("""
                        INSERT INTO syllabus_unit (id, syllabus_id, parent_id, depth, seq, title, length)
                        VALUES (:id, :syllabus, :parent, :depth, :seq, :title, :length)
                        """, p.addValue("id", id));
            } else {
                jdbc.update("""
                        UPDATE syllabus_unit SET parent_id = :parent, depth = :depth, seq = :seq, title = :title,
                               length = :length, updated_at = now()
                         WHERE id = :id
                        """, p.addValue("id", id));
            }
            keptUnits.add(id);
            if (!leaf) {
                if (unit.portions() != null && !unit.portions().isEmpty()) {
                    throw new VacademyException("\"" + title + "\" has smaller units, so its portions must move into them");
                }
                writeUnits(syllabusId, id, depth + 1, unit.children(), knownUnits, knownPortions, keptUnits, keptPortions);
                continue;
            }
            List<PortionInput> portions = unit.portions() == null ? new ArrayList<>() : new ArrayList<>(unit.portions());
            portions.removeIf(pi -> pi == null || nz(pi.text()).isBlank());
            if (portions.isEmpty()) portions.add(new PortionInput(null, title));
            int pseq = 0;
            for (PortionInput portion : portions) {
                pseq++;
                String text = portion.text().trim();
                String pid = portion.id() != null && knownPortions.contains(portion.id()) ? portion.id() : null;
                MapSqlParameterSource pp = new MapSqlParameterSource("unit", id).addValue("seq", pseq).addValue("text", text);
                if (pid == null) {
                    pid = UUID.randomUUID().toString();
                    jdbc.update("INSERT INTO syllabus_portion (id, unit_id, seq, text) VALUES (:id, :unit, :seq, :text)",
                            pp.addValue("id", pid));
                } else {
                    jdbc.update("""
                            UPDATE syllabus_portion SET unit_id = :unit, seq = :seq, text = :text, updated_at = now()
                             WHERE id = :id
                            """, pp.addValue("id", pid));
                }
                keptPortions.add(pid);
            }
        }
    }

    private Set<String> ancestorsAndSelf(String unitId, Set<String> within) {
        Set<String> out = new HashSet<>();
        String id = unitId;
        while (id != null && within.contains(id) && out.add(id)) {
            List<String> parent = jdbc.queryForList("SELECT parent_id FROM syllabus_unit WHERE id = :id",
                    Map.of("id", id), String.class);
            id = parent.isEmpty() ? null : parent.get(0);
        }
        return out;
    }

    private Set<String> taughtAmong(Set<String> portionIds) {
        return new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT portion_id FROM batch_portion_taught WHERE portion_id IN (:ids)",
                Map.of("ids", portionIds), String.class));
    }

    private boolean hasTaught(String syllabusId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM batch_portion_taught t JOIN syllabus_portion p ON p.id = t.portion_id
                  JOIN syllabus_unit u ON u.id = p.unit_id WHERE u.syllabus_id = :id
                """, Map.of("id", syllabusId), Integer.class);
        return n != null && n > 0;
    }

    private void hardDelete(String syllabusId) {
        if (hasTaught(syllabusId)) {
            throw new VacademyException("Batches have marked portions of this syllabus taught, so it cannot be replaced");
        }
        Map<String, String> p = Map.of("id", syllabusId);
        jdbc.update("DELETE FROM batch_plan_pin WHERE plan_id IN (SELECT id FROM batch_plan WHERE syllabus_id = :id)", p);
        jdbc.update("DELETE FROM batch_portion_taught WHERE plan_id IN (SELECT id FROM batch_plan WHERE syllabus_id = :id)", p);
        jdbc.update("DELETE FROM batch_plan WHERE syllabus_id = :id", p);
        jdbc.update("""
                DELETE FROM syllabus_portion WHERE unit_id IN (SELECT id FROM syllabus_unit WHERE syllabus_id = :id)
                """, p);
        jdbc.update("UPDATE syllabus_unit SET parent_id = NULL WHERE syllabus_id = :id", p);
        jdbc.update("DELETE FROM syllabus_unit WHERE syllabus_id = :id", p);
        jdbc.update("DELETE FROM syllabus WHERE id = :id", p);
    }

    // ------------------------------------------------------------------ helpers

    Map<String, Object> syllabusRow(String instituteId, String syllabusId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT * FROM syllabus WHERE id = :id AND institute_id = :inst AND status = 'ACTIVE'
                """, Map.of("id", nz(syllabusId), "inst", instituteId));
        if (rows.isEmpty()) throw new VacademyException("Syllabus not found");
        return rows.get(0);
    }

    private void requireLevelOfCourse(String packageId, String levelId) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM package_session WHERE package_id = :p AND level_id = :l AND status <> 'DELETED'
                """, Map.of("p", packageId, "l", levelId), Integer.class);
        if (n == null || n == 0) throw new VacademyException("That level is not part of this course");
    }

    /** Re-points the index at a copy of {@code unit} with a length (records are immutable). */
    private static UnitInput withLength(UnitInput unit, int length, Map<String, UnitInput> index, String key,
                                        List<UnitInput> roots) {
        UnitInput copy = new UnitInput(unit.id(), unit.title(), length, unit.children(), unit.portions());
        replaceIn(roots, unit, copy);
        index.put(key, copy);
        return copy;
    }

    private static boolean replaceIn(List<UnitInput> list, UnitInput from, UnitInput to) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == from) {
                list.set(i, to);
                return true;
            }
            if (replaceIn(list.get(i).children(), from, to)) return true;
        }
        return false;
    }

    private static void checkLeaves(List<UnitInput> units, List<RowError> errors) {
        for (UnitInput u : units) {
            if (!u.children().isEmpty()) {
                if (u.length() != null || !u.portions().isEmpty()) {
                    errors.add(new RowError(0, "\"" + u.title()
                            + "\" has smaller units under it, so its length and portions belong on those units"));
                }
                checkLeaves(u.children(), errors);
            }
        }
    }

    /** units, lowest units, portions (empty lowest units count as one), total length. */
    private static int[] count(List<UnitInput> units) {
        int[] c = new int[4];
        for (UnitInput u : units) {
            c[0]++;
            if (u.children() == null || u.children().isEmpty()) {
                c[1]++;
                c[2] += Math.max(1, u.portions() == null ? 0 : u.portions().size());
                c[3] += u.length() == null ? 1 : u.length();
            } else {
                int[] sub = count(u.children());
                for (int i = 0; i < 4; i++) c[i] += sub[i];
            }
        }
        return c;
    }

    private static List<String> labels(List<String> in) {
        List<String> def = List.of("Unit", "Chapter", "Topic");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String v = in != null && in.size() > i && in.get(i) != null ? in.get(i).trim() : "";
            out.add(v.isEmpty() ? def.get(i) : (v.length() > 64 ? v.substring(0, 64) : v));
        }
        return out;
    }

    private static String name(String name) {
        String n = nz(name).trim();
        if (n.isEmpty()) return "Syllabus";
        return n.length() > 255 ? n.substring(0, 255) : n;
    }

    private static String oneOf(String value, List<String> allowed, String fallback) {
        return value != null && allowed.contains(value) ? value : fallback;
    }

    private static String norm(String s) {
        return nz(s).trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static String nz(String s) {
        return s == null ? "" : s;
    }
}
