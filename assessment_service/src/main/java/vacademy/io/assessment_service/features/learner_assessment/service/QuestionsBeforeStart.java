package vacademy.io.assessment_service.features.learner_assessment.service;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The question list of a test ({@code questions-of-sections}) in its learner view: it holds the
 * questions of a test the caller has an attempt of, whatever the status of the attempt. Starting a
 * test creates the attempt and hands out the same questions. Every play mode follows the rule; the
 * staff view does not come through here.
 *
 * <p>The switch is the one of {@link ResultBeforeEnd}, {@code assessment.result-before-end.mode}:
 * {@code off} = no check and no read; {@code log} (default) = write the line of that rule with
 * {@code reason=no_attempt} when the caller has no attempt of a test, and answer; {@code enforce} =
 * write the same line, and the sections of that test come back as empty lists. The line shows no
 * attempt and is written at most once in ten minutes for a caller and reason.
 *
 * <p>One read finds the tests the caller has an attempt of. When it fails, the answer stays as it
 * is and the line says {@code reason=unknown}.
 *
 * <p>The rule does not apply to platform super admins, nor to a test of an institute where the
 * caller's signed token names a staff role. This service loads the roles of the {@code clientId}
 * institute only, so staff whose request names no institute get the learner view; the same read
 * then asks for the institutes of the token too. A {@code TEACHER} role next to a learner role
 * does not count, because sign-up can grant it.
 */
@Component
public class QuestionsBeforeStart {

    static final String ROUTE = "questions-of-sections";
    private static final String NO_ATTEMPT = "no_attempt";
    private static final String UNKNOWN = "unknown";

    private static final Set<String> LEARNER = Set.of("STUDENT", "PARENT", "GUARDIAN");
    private static final Set<String> COMMERCE = Set.of("COMMERCE_STORE_MANAGER", "COMMERCE_WAREHOUSE_STAFF",
            "COMMERCE_POS_CASHIER", "COMMERCE_ACCOUNTANT");

    /**
     * Those of the tests the caller has an attempt of. One registration for a test
     * ({@code assessment_user_registration_unique}); its attempts are found by {@code idx_sa_registration}.
     */
    static final String STARTED_SQL = """
            SELECT r.assessment_id FROM assessment_user_registration r
            WHERE r.user_id = :user AND r.assessment_id IN (:tests)
            AND EXISTS (SELECT 1 FROM student_attempt t WHERE t.registration_id = r.id)
            """;

    /** The same, and those of the tests that belong to an institute the caller is staff of ({@code idx_aim_institute}). */
    static final String STARTED_OR_STAFF_SQL = STARTED_SQL + """
            UNION
            SELECT aim.assessment_id FROM assessment_institute_mapping aim
            WHERE aim.institute_id IN (:institutes) AND aim.assessment_id IN (:tests)
            """;

    private final ResultBeforeEnd resultBeforeEnd;
    private final NamedParameterJdbcTemplate jdbc;

    public QuestionsBeforeStart(ResultBeforeEnd resultBeforeEnd, NamedParameterJdbcTemplate jdbc) {
        this.resultBeforeEnd = resultBeforeEnd;
        this.jdbc = jdbc;
    }

    /**
     * The sections whose questions are left out of the learner view: always none in off and log
     * mode. {@code tests} holds the test of each section the answer has questions of; a section
     * without a test has no attempt.
     */
    public Set<String> leftOut(CustomUserDetails user, Map<String, Assessment> tests) {
        String mode = resultBeforeEnd.mode();
        if (ReportRuleLines.OFF.equals(mode) || user == null || tests.isEmpty()) {
            return Set.of();
        }
        Assessment first = tests.values().iterator().next();
        try {
            if (AssessmentInstituteGuard.isSuperAdmin(user)) {
                return Set.of();
            }
            Set<String> open = open(user, tests.values());
            List<String> without = tests.keySet().stream()
                    .filter(section -> tests.get(section) == null || !open.contains(tests.get(section).getId())).toList();
            if (without.isEmpty()) {
                return Set.of();
            }
            resultBeforeEnd.noteWithoutAttempt(ROUTE, user, tests.get(without.get(0)), NO_ATTEMPT);
            return ReportRuleLines.ENFORCE.equals(mode) ? Set.copyOf(without) : Set.of();
        } catch (RuntimeException e) {
            resultBeforeEnd.noteFailed(e);
            resultBeforeEnd.noteWithoutAttempt(ROUTE, user, first, UNKNOWN);
            return Set.of();
        }
    }

    /** The ids of the tests whose questions the caller may see here. */
    private Set<String> open(CustomUserDetails user, Collection<Assessment> tests) {
        Set<String> ids = tests.stream().filter(Objects::nonNull).map(Assessment::getId).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Set.of();
        }
        MapSqlParameterSource given = new MapSqlParameterSource()
                .addValue("user", user.getUserId(), Types.VARCHAR).addValue("tests", ids);
        List<String> institutes = staffInstitutes();
        return new HashSet<>(institutes.isEmpty() ? jdbc.queryForList(STARTED_SQL, given, String.class)
                : jdbc.queryForList(STARTED_OR_STAFF_SQL, given.addValue("institutes", institutes), String.class));
    }

    /** The institutes where the caller's signed token names a staff role. The request was signed in with this token. */
    private static List<String> staffInstitutes() {
        String header = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getHeader("Authorization") : null;
        if (header == null || !header.startsWith("Bearer ")
                || !(JwtService.parseSignedClaims(header.substring(7)).get("authorities") instanceof Map<?, ?> held)) {
            return List.of();
        }
        List<String> institutes = new ArrayList<>();
        held.forEach((institute, entry) -> {
            if (entry instanceof Map<?, ?> at && at.get("roles") instanceof Collection<?> roles && staff(roles)) {
                institutes.add(institute.toString());
            }
        });
        return institutes;
    }

    /** Whether these roles at one institute make their holder staff there, as {@link AssessmentInstituteGuard} says it. */
    private static boolean staff(Collection<?> roles) {
        Set<String> names = roles.stream().filter(Objects::nonNull)
                .map(role -> role.toString().trim().toUpperCase(Locale.ROOT)).collect(Collectors.toCollection(HashSet::new));
        names.remove("");
        boolean learner = names.removeAll(LEARNER);
        names.removeAll(COMMERCE);
        if (learner) {
            names.remove("TEACHER");
        }
        return !names.isEmpty();
    }
}
