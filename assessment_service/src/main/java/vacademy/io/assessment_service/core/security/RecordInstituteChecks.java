package vacademy.io.assessment_service.core.security;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryAccess;

import java.util.List;

/**
 * Whether the records a request names belong to an institute. Each query returns the named
 * records that exist and are NOT the institute's; ids that match nothing are ignored, so the
 * route itself answers "not found".
 */
@Component
public class RecordInstituteChecks {

    private static final int BATCH = 1000;
    /** The dashboard's placeholder id while an assessment has not been saved yet. */
    private static final String NEW_ASSESSMENT = "defaultId";

    private static final String MAPPED = """
            EXISTS (SELECT 1 FROM assessment_institute_mapping im
                     WHERE im.assessment_id = %s AND im.institute_id = :institute)
            """;

    private static final String ASSESSMENTS = """
            SELECT COUNT(*) FROM assessment a WHERE a.id IN (:ids) AND NOT
            """ + " " + MAPPED.formatted("a.id");

    private static final String SECTIONS = """
            SELECT COUNT(*) FROM section s WHERE s.id IN (:ids) AND NOT
            """ + " " + MAPPED.formatted("s.assessment_id");

    private static final String REGISTRATIONS = """
            SELECT COUNT(*) FROM assessment_user_registration r
             WHERE r.id IN (:ids) AND r.institute_id IS DISTINCT FROM :institute AND NOT
            """ + " " + MAPPED.formatted("r.assessment_id");

    private static final String ATTEMPTS = """
            SELECT COUNT(*) FROM student_attempt t JOIN assessment_user_registration r ON r.id = t.registration_id
             WHERE t.id IN (:ids) AND r.institute_id IS DISTINCT FROM :institute AND NOT
            """ + " " + MAPPED.formatted("r.assessment_id");

    private static final String REATTEMPT_REQUESTS = """
            SELECT COUNT(*) FROM assessment_reattempt_request q
             WHERE q.id IN (:ids) AND q.institute_id IS DISTINCT FROM :institute
            """;

    private static final String EXPORT_JOBS = """
            SELECT COUNT(*) FROM assessment_report_export_job j
             WHERE j.id IN (:ids) AND j.institute_id IS DISTINCT FROM :institute
            """;

    private static final String PAPERS_READ = """
            SELECT COUNT(*) FROM question_paper p
             WHERE p.id IN (:ids) AND p.access IS DISTINCT FROM 'PUBLIC' AND p.created_by_user_id IS DISTINCT FROM :user
               AND NOT EXISTS (SELECT 1 FROM institute_question_paper ip
                                WHERE ip.question_paper_id = p.id AND ip.institute_id IN (:institute, :library))
            """;

    private static final String PAPERS_CHANGED = """
            SELECT COUNT(*) FROM question_paper p
             WHERE p.id IN (:ids) AND p.created_by_user_id IS DISTINCT FROM :user
               AND NOT EXISTS (SELECT 1 FROM institute_question_paper ip
                                WHERE ip.question_paper_id = p.id AND ip.institute_id = :institute)
            """;

    /**
     * Many older questions carry no institute_id; their institutes are then those of the papers
     * and assessments that hold them. A question no institute holds is nobody's.
     */
    private static final String QUESTIONS = """
            SELECT COUNT(*) FROM question q
             WHERE q.id IN (:ids) AND q.institute_id IS DISTINCT FROM :institute
               AND NOT EXISTS (SELECT 1 FROM question_question_paper_mapping m
                                 JOIN institute_question_paper ip ON ip.question_paper_id = m.question_paper_id
                                WHERE m.question_id = q.id AND ip.institute_id = :institute)
               AND NOT EXISTS (SELECT 1 FROM question_assessment_section_mapping m
                                 JOIN section s ON s.id = m.section_id
                                 JOIN assessment_institute_mapping im ON im.assessment_id = s.assessment_id
                                WHERE m.question_id = q.id AND im.institute_id = :institute)
               AND (q.institute_id IS NOT NULL
                    OR EXISTS (SELECT 1 FROM question_question_paper_mapping m
                                 JOIN institute_question_paper ip ON ip.question_paper_id = m.question_paper_id
                                WHERE m.question_id = q.id)
                    OR EXISTS (SELECT 1 FROM question_assessment_section_mapping m
                                 JOIN section s ON s.id = m.section_id
                                 JOIN assessment_institute_mapping im ON im.assessment_id = s.assessment_id
                                WHERE m.question_id = q.id))
            """;

    private static final String QUESTIONS_USED = QUESTIONS + " " + """
               AND q.institute_id IS DISTINCT FROM :library
               AND NOT EXISTS (SELECT 1 FROM question_question_paper_mapping m
                                 JOIN question_paper p ON p.id = m.question_paper_id
                                WHERE m.question_id = q.id AND p.access = 'PUBLIC')
               AND NOT EXISTS (SELECT 1 FROM question_question_paper_mapping m
                                 JOIN institute_question_paper ip ON ip.question_paper_id = m.question_paper_id
                                WHERE m.question_id = q.id AND ip.institute_id = :library)
            """;

    private static final String PARTICIPANT = """
            SELECT COUNT(*) FROM assessment a
             WHERE a.id IN (:ids) AND a.assessment_visibility IS DISTINCT FROM 'PUBLIC'
               AND NOT EXISTS (SELECT 1 FROM assessment_user_registration r
                                WHERE r.assessment_id = a.id AND r.user_id = :user)
               AND NOT
            """ + " " + MAPPED.formatted("a.id");

    private final NamedParameterJdbcTemplate jdbc;
    private final QuestionLibraryAccess questionLibraryAccess;

    public RecordInstituteChecks(NamedParameterJdbcTemplate jdbc, QuestionLibraryAccess questionLibraryAccess) {
        this.jdbc = jdbc;
        this.questionLibraryAccess = questionLibraryAccess;
    }

    /** Null when everything named is the institute's (or may be used by it); otherwise the reason. */
    public String refusal(String institute, String user, AssessmentInstituteGuard.Claim c) {
        if (foreign(ASSESSMENTS, saved(c.assessments()), institute, user)) return "assessment_not_in_institute";
        if (foreign(SECTIONS, c.sections(), institute, user)) return "section_not_in_institute";
        if (foreign(ATTEMPTS, c.attempts(), institute, user)) return "attempt_not_in_institute";
        if (foreign(REGISTRATIONS, c.registrations(), institute, user)) return "registration_not_in_institute";
        if (foreign(REATTEMPT_REQUESTS, c.reattemptRequests(), institute, user)) return "reattempt_request_not_in_institute";
        if (foreign(EXPORT_JOBS, c.exportJobs(), institute, user)) return "export_job_not_in_institute";
        if (foreign(PAPERS_READ, c.papersRead(), institute, user)) return "paper_not_in_institute";
        if (foreign(PAPERS_CHANGED, c.papersChanged(), institute, user)) return "paper_not_in_institute";
        if (foreign(QUESTIONS_USED, c.questionsUsed(), institute, user)) return "question_not_in_institute";
        if (foreign(QUESTIONS, c.questionsChanged(), institute, user)) return "question_not_in_institute";
        return null;
    }

    /** {@code institute} is null when the caller holds no role in the one they named. */
    public String participantRefusal(String user, String institute, List<String> assessments) {
        return foreign(PARTICIPANT, saved(assessments), institute, user) ? "not_a_participant" : null;
    }

    private static List<String> saved(List<String> assessments) {
        return assessments.stream().filter(id -> !NEW_ASSESSMENT.equals(id)).toList();
    }

    private boolean foreign(String sql, List<String> ids, String institute, String user) {
        for (int from = 0; from < ids.size(); from += BATCH) {
            String library = questionLibraryAccess.ownerInstituteId();
            Integer found = jdbc.queryForObject(sql, new MapSqlParameterSource()
                    .addValue("ids", ids.subList(from, Math.min(ids.size(), from + BATCH)))
                    .addValue("institute", institute, java.sql.Types.VARCHAR)
                    .addValue("library", library == null ? "" : library, java.sql.Types.VARCHAR)
                    .addValue("user", user, java.sql.Types.VARCHAR), Integer.class);
            if (found != null && found > 0) {
                return true;
            }
        }
        return false;
    }
}
