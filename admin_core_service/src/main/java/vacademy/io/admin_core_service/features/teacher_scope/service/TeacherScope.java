package vacademy.io.admin_core_service.features.teacher_scope.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * What the "Teachers see only their assigned batches" setting (TEACHER_SCOPE_SETTING) means for
 * one caller in one institute.
 *
 * <p>{@code restricted} is true only when the setting is on and the caller holds TEACHER but not
 * ADMIN in the institute (and is not a platform super admin). A restricted caller sees only
 * {@code batchIds} (their ACTIVE faculty assignments) and the courses those batches belong to;
 * with no assignments they see nothing. Everyone else is {@link #OPEN}: exactly today's behaviour.
 *
 * @param courseByBatch assigned batch (package_session) id → its course (package) id
 */
public record TeacherScope(boolean enabled, boolean restricted, Map<String, String> courseByBatch) {

    /** The id put in a batch filter that must match nothing (no SQL IN list can be empty). */
    public static final String NONE = "__NONE__";

    public static final TeacherScope OFF = new TeacherScope(false, false, Map.of());
    public static final TeacherScope OPEN = new TeacherScope(true, false, Map.of());

    public TeacherScope {
        courseByBatch = courseByBatch == null ? Map.of() : Map.copyOf(withoutNullKeys(courseByBatch));
    }

    /**
     * The scoping decision. The assignments are loaded only for a restricted caller.
     *
     * @param settingOn  TEACHER_SCOPE_SETTING.enabled for the institute
     * @param teacher    the caller holds TEACHER in the institute
     * @param admin      the caller holds ADMIN in the institute, or is a platform super admin
     */
    public static TeacherScope decide(boolean settingOn, boolean teacher, boolean admin,
                                      Supplier<Map<String, String>> assignments) {
        if (!settingOn) {
            return OFF;
        }
        if (admin || !teacher) {
            return OPEN;
        }
        Map<String, String> assigned = assignments == null ? null : assignments.get();
        return new TeacherScope(true, true, assigned == null ? Map.of() : assigned);
    }

    public Set<String> batchIds() {
        return courseByBatch.keySet();
    }

    public Set<String> courseIds() {
        return new LinkedHashSet<>(courseByBatch.values().stream().filter(v -> v != null && !v.isEmpty()).toList());
    }

    public boolean allowsBatch(String packageSessionId) {
        return !restricted || (packageSessionId != null && courseByBatch.containsKey(packageSessionId));
    }

    public boolean allowsCourse(String courseId) {
        return !restricted || (courseId != null && courseByBatch.containsValue(courseId));
    }

    /**
     * A batch filter narrowed to this scope. Unrestricted: {@code requested} unchanged. Restricted:
     * the requested batches that are assigned, or every assigned batch when none was requested;
     * {@code [NONE]} when that leaves nothing, so the filter matches no row (never "no filter").
     */
    public List<String> narrowBatchFilter(Collection<String> requested) {
        if (!restricted) {
            return requested == null ? null : new ArrayList<>(requested);
        }
        List<String> clean = requested == null ? List.of()
                : requested.stream().filter(id -> id != null && !id.isBlank()).toList();
        List<String> narrowed = clean.isEmpty()
                ? new ArrayList<>(courseByBatch.keySet())
                : clean.stream().filter(courseByBatch::containsKey).distinct().toList();
        return narrowed.isEmpty() ? List.of(NONE) : new ArrayList<>(narrowed);
    }

    /** Keeps the items whose batch id is in scope (all of them when unrestricted). */
    public <T> List<T> keepBatches(Collection<T> items, java.util.function.Function<T, String> batchId) {
        if (items == null) {
            return new ArrayList<>();
        }
        if (!restricted) {
            return new ArrayList<>(items);
        }
        return items.stream().filter(item -> item != null && allowsBatch(batchId.apply(item))).toList();
    }

    private static Map<String, String> withoutNullKeys(Map<String, String> map) {
        Map<String, String> copy = new java.util.LinkedHashMap<>();
        map.forEach((k, v) -> {
            if (k != null) {
                copy.put(k, v == null ? "" : v);
            }
        });
        return copy;
    }
}
