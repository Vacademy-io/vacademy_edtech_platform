package vacademy.io.assessment_service.features.learner_assessment.repository;

import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each statement of {@link ReleasedClassFiguresRepository} answers with the columns and figures of
 * the statement of the same name that the class figures use for every started attempt, with one
 * condition replaced: the attempt has ended and its result is open. Each text is compared with
 * that statement, step by step where it is built differently, so a change to one of the two is
 * seen here.
 */
class ReleasedClassFiguresRepositoryTest {

    private static final String ENDED_AND_OPEN = "AND sa.status = 'ENDED'"
            + " AND sa.report_release_status IS DISTINCT FROM 'PENDING'"
            + " AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')";

    private static Method method(Class<?> repository, String name) {
        List<Method> named = Arrays.stream(repository.getMethods()).filter(m -> m.getName().equals(name)).toList();
        assertThat(named).as(repository.getSimpleName() + "." + name).hasSize(1);
        return named.get(0);
    }

    private static String sql(Class<?> repository, String name) {
        Query query = method(repository, name).getAnnotation(Query.class);
        assertThat(query).as(name).isNotNull();
        assertThat(query.nativeQuery()).as(name).isTrue();
        return query.value().replaceAll("\\s+", " ").trim();
    }

    private static List<String> parameters(Class<?> repository, String name) {
        return Arrays.stream(method(repository, name).getParameters())
                .map(p -> p.getAnnotation(Param.class).value() + ":" + p.getType().getSimpleName()).toList();
    }

    /** The statement for every started attempt with each {@code part} replaced by the text after it. */
    private static void assertSameButFor(Class<?> everyStarted, String name, String... parts) {
        String expected = sql(everyStarted, name);
        for (int i = 0; i < parts.length; i += 2) {
            expected = replaced(expected, parts[i], parts[i + 1]);
        }
        assertThat(sql(ReleasedClassFiguresRepository.class, name)).as(name).isEqualTo(expected);
        assertSameAnswerType(everyStarted, name);
    }

    private static void assertSameAnswerType(Class<?> everyStarted, String name) {
        assertThat(method(ReleasedClassFiguresRepository.class, name).getReturnType())
                .isEqualTo(method(everyStarted, name).getReturnType());
    }

    /** Replaces a part that is there exactly once. */
    private static String replaced(String sql, String part, String replacement) {
        assertThat(sql.split(java.util.regex.Pattern.quote(part), -1)).as(part + " in " + sql).hasSize(2);
        return sql.replace(part, replacement);
    }

    private static String before(String sql, String part) {
        assertThat(sql).contains(part);
        return sql.substring(0, sql.indexOf(part));
    }

    private static String from(String sql, String part) {
        assertThat(sql).contains(part);
        return sql.substring(sql.indexOf(part));
    }

    @Test
    void theLeaderboardCountsEndedAttemptsWithAnOpenResult() {
        // The number of participants is read once, not joined to every row.
        assertSameButFor(StudentAttemptRepository.class, "findLeaderBoardForAssessmentAndInstituteId",
                "AND sa.status IN ('LIVE', 'ENDED')", ENDED_AND_OPEN,
                "NULLIF(t.totalParticipants * 1.0, 0)", "NULLIF((SELECT totalParticipants FROM TotalParticipants) * 1.0, 0)",
                "FROM RankedAttempts as ra,TotalParticipants as t", "FROM RankedAttempts as ra");
        assertThat(parameters(ReleasedClassFiguresRepository.class, "findLeaderBoardForAssessmentAndInstituteId"))
                .containsExactly("assessmentId:String", "instituteId:String", "statusList:List", "releasedOnly:boolean");
    }

    @Test
    void theOverviewCountsEndedAttemptsWithAnOpenResult() {
        assertSameButFor(StudentAttemptRepository.class, "findAssessmentOverviewDetails",
                "AND sa.status IN ('ENDED', 'LIVE')", ENDED_AND_OPEN);
        assertThat(parameters(ReleasedClassFiguresRepository.class, "findAssessmentOverviewDetails"))
                .containsExactly("assessmentId:String", "instituteId:String", "releasedOnly:boolean");
    }

    @Test
    void theMarksAndRanksCountEndedAttemptsWithAnOpenResult() {
        assertSameButFor(StudentAttemptRepository.class, "findMarkRankForAssessment",
                "AND sa.status in ('ENDED','LIVE')", ENDED_AND_OPEN,
                "NULLIF(t.totalParticipants * 1.0, 0)", "NULLIF((SELECT totalParticipants FROM TotalParticipants) * 1.0, 0)",
                "FROM RankedAttempts r, TotalParticipants t", "FROM RankedAttempts r");
        assertThat(parameters(ReleasedClassFiguresRepository.class, "findMarkRankForAssessment"))
                .containsExactly("assessmentId:String", "instituteId:String", "releasedOnly:boolean");
    }

    @Test
    void oneAttemptIsRankedAmongEndedAttemptsWithAnOpenResultAndIsAlwaysCountedItself() {
        assertSameButFor(StudentAttemptRepository.class, "findParticipantsQuestionOverallDetails",
                "AND sa.status IN ('LIVE', 'ENDED')",
                "AND (sa.id = :attemptId OR (sa.status = 'ENDED'"
                        + " AND sa.report_release_status IS DISTINCT FROM 'PENDING'"
                        + " AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')))");
        assertThat(parameters(ReleasedClassFiguresRepository.class, "findParticipantsQuestionOverallDetails"))
                .containsExactly("assessmentId:String", "instituteId:String", "attemptId:String", "releasedOnly:boolean");
    }

    @Test
    void theSectionFiguresCountEndedAttemptsWithAnOpenResult() {
        String name = "findSectionWiseAggregation";
        String everyStarted = sql(QuestionWiseMarksRepository.class, name);
        String counted = sql(ReleasedClassFiguresRepository.class, name);
        String marksOfASection = "JOIN ( SELECT attempt_id, section_id, SUM(marks) AS total_marks FROM question_wise_marks"
                + " WHERE assessment_id = :assessmentId GROUP BY attempt_id, section_id ) attempt_marks"
                + " ON attempt_marks.attempt_id = qwm.attempt_id AND attempt_marks.section_id = qwm.section_id ";
        String rows = " FROM question_wise_marks qwm";
        String figures = before(everyStarted, rows).replace("attempt_marks.", "answers.").replace("qwm.", "answers.");
        // The same figures over the same rows; the marks of an attempt's section are added up in the pass that reads them.
        assertThat(counted).isEqualTo(figures + " FROM ( SELECT qwm.section_id, qwm.status,"
                + " SUM(qwm.marks) OVER (PARTITION BY qwm.attempt_id, qwm.section_id) AS total_marks"
                + replaced(replaced(before(from(everyStarted, rows), " GROUP BY qwm.section_id"), marksOfASection, ""),
                        "AND sa.status IN ('LIVE', 'ENDED')", ENDED_AND_OPEN)
                + " ) answers GROUP BY answers.section_id");
        assertSameAnswerType(QuestionWiseMarksRepository.class, name);

        assertSameButFor(QuestionWiseMarksRepository.class, "findSectionAnswerMarks",
                "AND sa.status IN ('LIVE', 'ENDED')", ENDED_AND_OPEN);
        for (String sections : List.of(name, "findSectionAnswerMarks")) {
            assertThat(parameters(ReleasedClassFiguresRepository.class, sections))
                    .containsExactly("assessmentId:String", "instituteId:String", "sectionIds:List", "releasedOnly:boolean");
        }
    }

    @Test
    void theOptionResponsesAreThoseOfEndedAttemptsWithAnOpenResult() {
        String name = "findOptionResponsesByAssessmentId";
        String everyStarted = sql(QuestionWiseMarksRepository.class, name);
        String rows = " FROM question_wise_marks qwm";
        // The same columns under the same conditions, of the answers that the test's registrations lead to.
        // The inner step stays a step of its own, so it can only follow the indexes of its two joins.
        assertThat(sql(ReleasedClassFiguresRepository.class, name)).isEqualTo(
                before(everyStarted, rows).replace("qwm.", "answers.")
                        + " FROM assessment_user_registration aur CROSS JOIN LATERAL ("
                        + " SELECT qwm.assessment_id, qwm.question_id, qwm.response_json FROM student_attempt sa"
                        + " JOIN question_wise_marks qwm ON qwm.attempt_id = sa.id WHERE sa.registration_id = aur.id "
                        + ENDED_AND_OPEN + " OFFSET 0 ) answers WHERE aur.assessment_id = :assessmentId AND "
                        + from(everyStarted, "qwm.assessment_id = :assessmentId").replace("qwm.", "answers."));
        assertSameAnswerType(QuestionWiseMarksRepository.class, name);
        assertThat(parameters(ReleasedClassFiguresRepository.class, name))
                .containsExactly("assessmentId:String", "releasedOnly:boolean");
    }

    @Test
    void everyStatementCarriesTheRowConditionOnceAndWritesNothing() {
        Method[] methods = ReleasedClassFiguresRepository.class.getMethods();
        assertThat(methods).hasSize(7);
        for (Method method : methods) {
            String sql = sql(ReleasedClassFiguresRepository.class, method.getName());
            assertThat(sql.split(":releasedOnly", -1)).as(method.getName()).hasSize(2);
            assertThat(sql.split("IS DISTINCT FROM 'PENDING'", -1)).as(method.getName()).hasSize(2);
            assertThat(sql).as(method.getName()).doesNotContain("'LIVE', 'ENDED'", "'ENDED', 'LIVE'", "('ENDED','LIVE')");
            assertThat(sql.toUpperCase()).as(method.getName())
                    .doesNotContain("UPDATE ", "INSERT ", "DELETE ", "FOR UPDATE", " LOCK ");
        }
    }
}
