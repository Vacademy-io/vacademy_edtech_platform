package vacademy.io.admin_core_service.features.elective.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.elective.dto.ElectiveDTOs;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Elective groups of a batch and what each student chose. Until a student has chosen in a group they
 * still see all of its subjects, so making a group never takes a subject away from anyone.
 */
@Service
@RequiredArgsConstructor
public class Electives {

    private final NamedParameterJdbcTemplate jdbc;
    /** Lazy: progress tracking is a large graph of its own and nothing in it needs electives to start. */
    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired
    private vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService progress;

    /** The institute a batch belongs to. */
    public String instituteOfBatch(String batchId) {
        return jdbc.query("""
                SELECT pi.institute_id FROM package_session ps JOIN package_institute pi ON pi.package_id = ps.package_id
                WHERE ps.id = :id LIMIT 1
                """, new MapSqlParameterSource("id", batchId), (rs, n) -> rs.getString(1)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Batch not found"));
    }

    public String batchOfGroup(String groupId) {
        return jdbc.query("SELECT package_session_id FROM batch_elective_group WHERE id = :id",
                new MapSqlParameterSource("id", groupId), (rs, n) -> rs.getString(1)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Elective group not found"));
    }

    public ElectiveDTOs.Batch ofBatch(String batchId) {
        return new ElectiveDTOs.Batch(batchId, batchName(batchId), subjects(batchId), groups(List.of(batchId)).getOrDefault(batchId, List.of()));
    }

    private List<ElectiveDTOs.Subject> subjects(String batchId) {
        return jdbc.query("""
                SELECT DISTINCT s.id, s.subject_name, ss.subject_order FROM subject_session ss JOIN subject s ON s.id = ss.subject_id
                WHERE ss.session_id = :batchId AND s.status = 'ACTIVE'
                ORDER BY ss.subject_order NULLS LAST, s.subject_name
                """, new MapSqlParameterSource("batchId", batchId),
                (rs, n) -> new ElectiveDTOs.Subject(rs.getString("id"), rs.getString("subject_name")));
    }

    private String batchName(String batchId) {
        return jdbc.query("""
                SELECT p.package_name, l.level_name, s.session_name FROM package_session ps
                LEFT JOIN package p ON p.id = ps.package_id LEFT JOIN level l ON l.id = ps.level_id
                LEFT JOIN session s ON s.id = ps.session_id WHERE ps.id = :id
                """, new MapSqlParameterSource("id", batchId), (rs, n) -> {
            List<String> parts = new ArrayList<>();
            for (String part : new String[]{rs.getString(1), rs.getString(2), rs.getString(3)}) {
                if (StringUtils.hasText(part) && !"DEFAULT".equalsIgnoreCase(part)) parts.add(part);
            }
            return String.join(" · ", parts);
        }).stream().findFirst().orElse("");
    }

    private Map<String, List<ElectiveDTOs.Group>> groups(Collection<String> batchIds) {
        Map<String, List<ElectiveDTOs.Group>> out = new LinkedHashMap<>();
        if (batchIds.isEmpty()) return out;
        MapSqlParameterSource params = new MapSqlParameterSource("ids", batchIds);
        Map<String, List<String>> subjectIds = new HashMap<>();
        jdbc.query("""
                SELECT es.group_id, es.subject_id FROM batch_elective_subject es
                JOIN batch_elective_group g ON g.id = es.group_id WHERE g.package_session_id IN (:ids)
                """, params, rs -> { subjectIds.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2)); });
        Map<String, Map<String, Long>> takers = new HashMap<>();
        jdbc.query("""
                SELECT group_id, subject_id, COUNT(DISTINCT user_id) AS n FROM learner_elective
                WHERE package_session_id IN (:ids) GROUP BY group_id, subject_id
                """, params, rs -> { takers.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getString(2), rs.getLong(3)); });
        jdbc.query("""
                SELECT id, package_session_id, name, choose_count FROM batch_elective_group
                WHERE package_session_id IN (:ids) ORDER BY created_at, name
                """, params, rs -> {
            String id = rs.getString("id");
            out.computeIfAbsent(rs.getString("package_session_id"), k -> new ArrayList<>()).add(new ElectiveDTOs.Group(id,
                    rs.getString("name"), rs.getInt("choose_count"), subjectIds.getOrDefault(id, List.of()),
                    takers.getOrDefault(id, Map.of())));
        });
        return out;
    }

    @Transactional
    public String saveGroup(String instituteId, ElectiveDTOs.SaveGroup request) {
        if (!StringUtils.hasText(request.name())) throw new InvalidRequestException("Give the group a name.");
        Set<String> wanted = new LinkedHashSet<>(request.subjectIds() == null ? List.of() : request.subjectIds());
        if (wanted.size() < 2) throw new InvalidRequestException("Put at least two subjects in the group, or there is nothing to choose.");
        int choose = request.chooseCount() == null ? 1 : request.chooseCount();
        if (choose < 1 || choose >= wanted.size()) {
            throw new InvalidRequestException("They must choose at least one subject, and fewer than the group holds.");
        }
        Set<String> ofBatch = new HashSet<>(subjects(request.batchId()).stream().map(ElectiveDTOs.Subject::id).toList());
        if (!ofBatch.containsAll(wanted)) throw new InvalidRequestException("One of the subjects is not in this batch.");
        String id = StringUtils.hasText(request.id()) ? request.id() : UUID.randomUUID().toString();
        MapSqlParameterSource params = new MapSqlParameterSource("id", id).addValue("instituteId", instituteId)
                .addValue("batchId", request.batchId()).addValue("name", request.name().trim()).addValue("choose", choose)
                .addValue("subjects", wanted);
        Integer elsewhere = jdbc.queryForObject("""
                SELECT COUNT(*) FROM batch_elective_subject es JOIN batch_elective_group g ON g.id = es.group_id
                WHERE g.package_session_id = :batchId AND g.id <> :id AND es.subject_id IN (:subjects)
                """, params, Integer.class);
        if (elsewhere != null && elsewhere > 0) throw new InvalidRequestException("A subject can be in only one group of a batch.");
        if (StringUtils.hasText(request.id())) {
            int changed = jdbc.update("""
                    UPDATE batch_elective_group SET name = :name, choose_count = :choose
                    WHERE id = :id AND package_session_id = :batchId
                    """, params);
            if (changed == 0) throw new ResourceNotFoundException("Elective group not found");
            jdbc.update("DELETE FROM batch_elective_subject WHERE group_id = :id AND subject_id NOT IN (:subjects)", params);
            // A choice of a subject that left the group no longer means anything.
            jdbc.update("DELETE FROM learner_elective WHERE group_id = :id AND subject_id NOT IN (:subjects)", params);
        } else {
            jdbc.update("""
                    INSERT INTO batch_elective_group (id, institute_id, package_session_id, name, choose_count)
                    VALUES (:id, :instituteId, :batchId, :name, :choose)
                    """, params);
        }
        for (String subjectId : wanted) {
            jdbc.update("""
                    INSERT INTO batch_elective_subject (id, group_id, subject_id) VALUES (:rowId, :id, :subjectId)
                    ON CONFLICT (group_id, subject_id) DO NOTHING
                    """, new MapSqlParameterSource("rowId", UUID.randomUUID().toString()).addValue("id", id).addValue("subjectId", subjectId));
        }
        return id;
    }

    /** With the group gone its subjects are taken by everyone again. */
    @Transactional
    public void deleteGroup(String groupId) {
        jdbc.update("DELETE FROM batch_elective_group WHERE id = :id", new MapSqlParameterSource("id", groupId));
    }

    /** One student's batches that have electives, with what they chose in each. */
    public List<ElectiveDTOs.Choice> ofLearner(String instituteId, String userId) {
        List<String> batchIds = jdbc.query("""
                SELECT DISTINCT m.package_session_id FROM student_session_institute_group_mapping m
                WHERE m.user_id = :userId AND m.institute_id = :instituteId AND m.status = 'ACTIVE'
                  AND EXISTS (SELECT 1 FROM batch_elective_group g WHERE g.package_session_id = m.package_session_id)
                """, new MapSqlParameterSource("userId", userId).addValue("instituteId", instituteId), (rs, n) -> rs.getString(1));
        Map<String, List<ElectiveDTOs.Group>> groups = groups(batchIds);
        List<ElectiveDTOs.Choice> out = new ArrayList<>();
        for (String batchId : batchIds) {
            out.add(new ElectiveDTOs.Choice(batchId, batchName(batchId), subjects(batchId),
                    groups.getOrDefault(batchId, List.of()), chosen(batchId, userId)));
        }
        return out;
    }

    private List<String> chosen(String batchId, String userId) {
        return jdbc.query("SELECT subject_id FROM learner_elective WHERE package_session_id = :batchId AND user_id = :userId",
                new MapSqlParameterSource("batchId", batchId).addValue("userId", userId), (rs, n) -> rs.getString(1));
    }

    /**
     * Replaces what the student chose in this batch. Each group takes exactly the number it asks for, or
     * none at all, which leaves the group undecided.
     */
    @Transactional
    public void choose(String batchId, String userId, Collection<String> subjectIds, String actorUserId) {
        Set<String> wanted = new LinkedHashSet<>(subjectIds == null ? List.of() : subjectIds);
        List<ElectiveDTOs.Group> groups = groups(List.of(batchId)).getOrDefault(batchId, List.of());
        Set<String> known = new HashSet<>();
        groups.forEach(g -> known.addAll(g.subjectIds()));
        if (!known.containsAll(wanted)) throw new InvalidRequestException("One of the subjects is not an elective of this batch.");
        for (ElectiveDTOs.Group group : groups) {
            List<String> picked = group.subjectIds().stream().filter(wanted::contains).toList();
            if (!picked.isEmpty() && picked.size() != group.chooseCount()) {
                throw new InvalidRequestException(group.name() + ": choose " + group.chooseCount() + ".");
            }
            MapSqlParameterSource params = new MapSqlParameterSource("groupId", group.id()).addValue("userId", userId);
            jdbc.update("DELETE FROM learner_elective WHERE group_id = :groupId AND user_id = :userId", params);
            for (String subjectId : picked) {
                jdbc.update("""
                        INSERT INTO learner_elective (id, group_id, package_session_id, user_id, subject_id, chosen_by_user_id)
                        VALUES (:id, :groupId, :batchId, :userId, :subjectId, :actor)
                        """, new MapSqlParameterSource("id", UUID.randomUUID().toString()).addValue("groupId", group.id())
                        .addValue("batchId", batchId).addValue("userId", userId).addValue("subjectId", subjectId)
                        .addValue("actor", actorUserId));
            }
        }
        recountAfterCommit(userId, batchId);
    }

    /**
     * Their course percentage divides by the subjects they take, so it changes with the choice. Recounted
     * once the choice is saved; a failure there leaves the old figure until their next activity.
     */
    private void recountAfterCommit(String userId, String batchId) {
        Runnable recount = () -> {
            try {
                if (progress != null) progress.updatePackageSessionCompletionPercentage(userId, batchId);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(Electives.class)
                        .warn("electives.progress_not_recounted userId={} batchId={}: {}", userId, batchId, e.getMessage());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            // On its own thread: work started here would join the transaction that has
                            // just finished and never be saved.
                            java.util.concurrent.CompletableFuture.runAsync(recount);
                        }
                    });
        } else {
            recount.run();
        }
    }

    /**
     * Subjects of these batches this person does not take: electives of a group they have chosen in, other
     * than the ones they chose. Empty for anyone with no choice recorded, staff included.
     */
    public Set<String> notTaken(String userId, Collection<String> batchIds) {
        if (!StringUtils.hasText(userId) || batchIds == null || batchIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.query("""
                SELECT es.subject_id FROM batch_elective_group g
                JOIN batch_elective_subject es ON es.group_id = g.id
                WHERE g.package_session_id IN (:batchIds)
                  AND EXISTS (SELECT 1 FROM learner_elective le WHERE le.group_id = g.id AND le.user_id = :userId)
                  AND NOT EXISTS (SELECT 1 FROM learner_elective le
                                  WHERE le.group_id = g.id AND le.user_id = :userId AND le.subject_id = es.subject_id)
                """, new MapSqlParameterSource("batchIds", batchIds).addValue("userId", userId), (rs, n) -> rs.getString(1)));
    }
}
