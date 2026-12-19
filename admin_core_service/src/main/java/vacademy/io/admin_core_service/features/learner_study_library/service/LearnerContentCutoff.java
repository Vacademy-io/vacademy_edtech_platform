package vacademy.io.admin_core_service.features.learner_study_library.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Study materials a learner keeps during a pause (Breaks and holds / journey status rules): all,
 * only what was released before the pause started, or none ({@link EnrolmentBreakGuard#contentCutoff}).
 * "Released" = the day the slide was added to its chapter (chapter_to_slides.created_at, the
 * slide's own created_at when that is missing).
 *
 * <p>Answered from the guard's in-memory snapshot first: a learner with no running pause (nearly
 * everyone) costs nothing, and only a restricted learner costs one indexed query per request.
 * Fail-open: if the lookup fails the list is returned unfiltered.
 */
@Slf4j
@Component
public class LearnerContentCutoff {

    @Autowired(required = false) private EnrolmentBreakGuard guard;
    @Autowired private NamedParameterJdbcTemplate named;

    /** The cut-off for this learner's batch: null = no restriction (see the guard). */
    public LocalDate cutoff(String userId, String packageSessionId) {
        if (guard == null || !guard.anyLive()) return null;
        return guard.contentCutoff(userId, packageSessionId, EnrolmentBreakGuard.Content.MATERIALS);
    }

    /**
     * Removes the slides this learner may not see from {@code slides} (slides of {@code chapterIds}),
     * given the batch's cut-off. Returns the same list when nothing is restricted.
     */
    public <T> List<T> filter(List<T> slides, Collection<String> chapterIds, LocalDate cutoff, Function<T, String> idOf) {
        if (cutoff == null || slides == null || slides.isEmpty()) return slides;
        if (EnrolmentBreakGuard.NOTHING.equals(cutoff)) return new java.util.ArrayList<>();
        Set<String> hidden = addedOnOrAfter(chapterIds, cutoff);
        if (hidden.isEmpty()) return slides;
        return slides.stream().filter(s -> !hidden.contains(idOf.apply(s))).collect(java.util.stream.Collectors.toList());
    }

    /**
     * For endpoints that only name a chapter: the cut-off of the learner's restricted batch that
     * holds this chapter, or null when no restricted batch holds it (the usual case, from memory).
     */
    public LocalDate cutoffForChapter(String userId, String chapterId) {
        if (guard == null || !guard.anyLive() || userId == null || chapterId == null) return null;
        Map<String, LocalDate> restricted = guard.contentCutoffs(userId, EnrolmentBreakGuard.Content.MATERIALS);
        if (restricted.isEmpty()) return null;
        try {
            List<String> batches = named.queryForList("""
                    SELECT DISTINCT package_session_id FROM chapter_package_session_mapping
                     WHERE chapter_id = :chapter AND package_session_id IN (:batches)
                       AND (status IS NULL OR status <> 'DELETED')
                    """, new MapSqlParameterSource("chapter", chapterId).addValue("batches", restricted.keySet()), String.class);
            LocalDate cutoff = null;
            for (String b : batches) {
                LocalDate c = restricted.get(b);
                if (c != null && (cutoff == null || c.isBefore(cutoff))) cutoff = c;
            }
            return cutoff;
        } catch (Exception e) {
            log.warn("[content-cutoff] chapter lookup failed for {}: {}", userId, e.getMessage());
            return null;
        }
    }

    private Set<String> addedOnOrAfter(Collection<String> chapterIds, LocalDate cutoff) {
        Set<String> out = new HashSet<>();
        if (chapterIds == null || chapterIds.isEmpty()) return out;
        try {
            named.query("""
                    SELECT cts.slide_id
                      FROM chapter_to_slides cts
                      JOIN slide s ON s.id = cts.slide_id
                     WHERE cts.chapter_id IN (:chapters)
                       AND COALESCE(cts.created_at, s.created_at) >= :cutoff
                    """, new MapSqlParameterSource("chapters", new HashSet<>(chapterIds))
                            .addValue("cutoff", Date.valueOf(cutoff)),
                    rs -> { out.add(rs.getString(1)); });
        } catch (Exception e) {
            log.warn("[content-cutoff] slide lookup failed: {}", e.getMessage());
        }
        return out;
    }
}
