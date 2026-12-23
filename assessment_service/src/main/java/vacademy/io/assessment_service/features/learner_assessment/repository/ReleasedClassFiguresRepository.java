package vacademy.io.assessment_service.features.learner_assessment.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.assessment_service.features.assessment.dto.LeaderBoardDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.AssessmentOverviewDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.MarksRankDto;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.response.ParticipantsQuestionOverallDetailDto;
import vacademy.io.assessment_service.features.assessment.entity.StudentAttempt;

import java.util.List;

/**
 * The class figures of a test, built only from attempts that are ended and whose result is open:
 * the attempt's status is {@code ENDED}, its release mark is not {@code PENDING}, and, where the
 * test keeps results until they are released ({@code releasedOnly}), the mark is {@code RELEASED}.
 *
 * <p>Each statement answers with the columns and figures of the one of the same name in
 * {@link vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository}
 * or {@link QuestionWiseMarksRepository}, with that row condition in place of its status
 * condition. The narrower condition makes the planner expect few rows, so the statements leave it
 * less to choose: the participants are counted once, a section's marks are added up in the pass that
 * reads them, and the attempts of the option answers are looked up from the test's registrations.
 * How the attempts of a registration are found stays the planner's choice, and only
 * {@code idx_sa_registration} (V25) finds them without reading the whole table: these statements
 * need that index, and need it valid. The caller's own attempt always stays in
 * {@link #findParticipantsQuestionOverallDetails}, which answers about that attempt.
 */
public interface ReleasedClassFiguresRepository extends Repository<StudentAttempt, String> {

    /** Ranks of the latest counted attempt of each learner. */
    @Query(value = """
            WITH RankedAttempts AS (
                            SELECT
                                sa.id AS attemptId,
                                aur.user_id AS userId,
                                aur.participant_name AS studentName,
                                aur.source_id AS batchId,
                                sa.total_time_in_seconds AS completionTimeInSeconds,
                                ROUND(CAST(sa.total_marks AS NUMERIC), 2) AS achievedMarks,
                                aur.status,
                                sa.submit_time,
                                ROW_NUMBER() OVER (PARTITION BY aur.user_id ORDER BY sa.created_at DESC) AS rn,
                                DENSE_RANK() OVER (ORDER BY sa.total_marks DESC NULLS LAST, sa.total_time_in_seconds ASC NULLS LAST) AS rank
                            FROM student_attempt sa
                            JOIN assessment_user_registration aur ON aur.id = sa.registration_id
                            WHERE aur.assessment_id = :assessmentId
                            AND aur.institute_id = :instituteId
                            AND sa.status = 'ENDED'
                            AND sa.report_release_status IS DISTINCT FROM 'PENDING'
                            AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')
                            AND (:statusList IS NULL OR aur.status IN (:statusList))
                        )
                        ,TotalParticipants AS (
                                        SELECT COUNT(*) AS totalParticipants FROM RankedAttempts WHERE rn = 1
                                    )
                        SELECT
                            rank,
                            attemptId,
                            userId,
                            studentName,
                            batchId,
                            completionTimeInSeconds,
                            achievedMarks,
                            status,
                            ROUND(CAST(100.0 * (1.0 - (CAST(ra.rank - 1 AS FLOAT) / NULLIF((SELECT totalParticipants FROM TotalParticipants) * 1.0, 0))) AS NUMERIC), 2) AS percentile
                        FROM RankedAttempts as ra
                        WHERE rn = 1
                        ORDER BY achievedMarks DESC NULLS LAST, completionTimeInSeconds ASC NULLS LAST
            """, nativeQuery = true)
    List<LeaderBoardDto> findLeaderBoardForAssessmentAndInstituteId(@Param("assessmentId") String assessmentId,
                                                                    @Param("instituteId") String instituteId,
                                                                    @Param("statusList") List<String> statusList,
                                                                    @Param("releasedOnly") boolean releasedOnly);

    /** Participants, average marks and average duration of the counted attempts. */
    @Query(value = """
            WITH LatestAttempts AS (
                SELECT
                    sa.id AS attemptId,
                    sa.total_marks AS achievedMarks,
                    sa.total_time_in_seconds AS totalTime,
                    aur.user_id AS userId,
                    sa.status AS attemptStatus,
                    ROW_NUMBER() OVER (PARTITION BY aur.user_id ORDER BY sa.created_at DESC) AS rn
                FROM student_attempt sa
                JOIN assessment_user_registration aur ON aur.id = sa.registration_id
                WHERE aur.assessment_id = :assessmentId
                AND aur.institute_id = :instituteId
                AND sa.status = 'ENDED'
                AND sa.report_release_status IS DISTINCT FROM 'PENDING'
                AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')
            ),
            AssessmentInfo AS (
                SELECT
                    a.id AS assessment_id,
                    a.created_at,
                    a.bound_start_time,
                    a.bound_end_time,
                    a.duration,
                    aim.subject_id
                FROM assessment a
                JOIN assessment_institute_mapping aim ON a.id = aim.assessment_id
                WHERE a.id = :assessmentId
                AND aim.institute_id = :instituteId
                LIMIT 1
            )
            SELECT
                ai.created_at AS createdOn,
                ai.bound_start_time AS startDateAndTime,
                ai.bound_end_time AS endDateAndTime,
                ai.duration AS durationInMin,
                ai.subject_id AS subjectId,
                COUNT(la.userId) AS totalParticipants,
                COALESCE(AVG(la.totalTime) FILTER (WHERE la.totalTime IS NOT NULL AND la.totalTime > 0), 0) AS averageDuration,
                COALESCE(AVG(la.achievedMarks), 0) AS averageMarks,
                COUNT(CASE WHEN la.attemptStatus = 'ENDED' THEN 1 END) AS totalAttempted,
                COUNT(CASE WHEN la.attemptStatus = 'LIVE' THEN 1 END) AS totalOngoing
            FROM AssessmentInfo ai
            LEFT JOIN LatestAttempts la ON 1=1
            WHERE la.rn = 1 OR la.rn IS NULL
            GROUP BY ai.created_at, ai.bound_start_time, ai.bound_end_time, ai.duration, ai.subject_id;
            """, nativeQuery = true)
    AssessmentOverviewDto findAssessmentOverviewDetails(@Param("assessmentId") String assessmentId,
                                                        @Param("instituteId") String instituteId,
                                                        @Param("releasedOnly") boolean releasedOnly);

    /** How many learners reached each mark. */
    @Query(value = """
            WITH LatestAttempts AS (
                SELECT sa.id AS attemptId, ROUND(CAST(sa.total_marks AS NUMERIC), 2) AS achievedMarks, aur.user_id AS userId,
                       ROW_NUMBER() OVER (PARTITION BY aur.user_id ORDER BY sa.created_at DESC) AS rn
                FROM student_attempt sa
                JOIN assessment_user_registration aur ON aur.id = sa.registration_id
                WHERE aur.assessment_id = :assessmentId
                AND aur.institute_id = :instituteId
                AND sa.status = 'ENDED'
                AND sa.report_release_status IS DISTINCT FROM 'PENDING'
                AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')
            ),
            RankedAttempts AS (
                SELECT achievedMarks,
                       DENSE_RANK() OVER (ORDER BY achievedMarks DESC) AS rank,
                       COUNT(*) OVER (PARTITION BY achievedMarks) AS noOfParticipants
                FROM LatestAttempts
                WHERE rn = 1
            ),
            TotalParticipants AS (
                SELECT COUNT(*) AS totalParticipants FROM LatestAttempts WHERE rn = 1
            )
            SELECT
                distinct r.achievedMarks as marks,
                r.rank as rank,
                r.noOfParticipants as noOfParticipants,
                ROUND(CAST(100.0 * (1.0 - (CAST(r.rank - 1 AS FLOAT) / NULLIF((SELECT totalParticipants FROM TotalParticipants) * 1.0, 0))) AS NUMERIC), 2) AS percentile
            FROM RankedAttempts r
            ORDER BY r.rank ASC
            """, nativeQuery = true)
    List<MarksRankDto> findMarkRankForAssessment(@Param("assessmentId") String assessmentId,
                                                 @Param("instituteId") String instituteId,
                                                 @Param("releasedOnly") boolean releasedOnly);

    /** One attempt with its rank among the counted attempts; the attempt asked for is always counted. */
    @Query(value = """
            WITH RankedAttempts AS (
                SELECT
                    sa.id AS attemptId,
                    aur.user_id AS userId,
                    sa.total_time_in_seconds AS completionTimeInSeconds,
                    sa.total_marks AS achievedMarks,
                    aur.status,
                    sa.submit_time AS submitTime,
                    sa.start_time AS startTime,
                    aim.subject_id AS subjectId,
                    ROW_NUMBER() OVER (PARTITION BY aur.user_id ORDER BY sa.created_at DESC) AS rn
                FROM student_attempt sa
                JOIN assessment_user_registration aur ON aur.id = sa.registration_id
                JOIN assessment a ON a.id = aur.assessment_id
                JOIN assessment_institute_mapping aim ON aim.assessment_id = a.id
                WHERE aur.assessment_id = :assessmentId
                AND aim.institute_id = :instituteId
                AND (sa.id = :attemptId OR (sa.status = 'ENDED'
                    AND sa.report_release_status IS DISTINCT FROM 'PENDING'
                    AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')))
                AND aur.status IN ('ACTIVE')
            ),
            TotalParticipants AS (
                SELECT COUNT(*) AS totalParticipants
                FROM assessment_user_registration aur2
                WHERE aur2.assessment_id = :assessmentId
            ),
            AttemptMarks AS (
                -- Same rule as AnswerStatus.readsByMarks and effective -- a positive mark the AI
                -- or a person gave that still says PENDING (or nothing), or a status that is
                -- none of the four (the PDF tool sent evaluated), reads by its marks; never a
                -- row marked not answered. The max is the row max_marks, else the paper max as in
                -- QuestionMaxResolver (newest mapping marking_json data.totalMark, else
                -- marks_per_question). No apostrophes or colons in these comments.
                SELECT
                    qwm.attempt_id,
                    qwm.marks,
                    CASE
                        WHEN qwm.mark_state IS DISTINCT FROM 'NOT_ANSWERED'
                             AND (((qwm.status IS NULL OR qwm.status = 'PENDING')
                                   AND qwm.marks > 0
                                   AND qwm.marks_source IN ('AI', 'AI_REVIEWED', 'MANUAL', 'TEACHER'))
                                  OR (qwm.status IS NOT NULL
                                      AND qwm.status NOT IN ('CORRECT', 'INCORRECT', 'PARTIAL_CORRECT', 'PENDING')))
                        THEN CASE
                            WHEN qwm.marks <= 0 THEN 'INCORRECT'
                            WHEN COALESCE(CASE WHEN qwm.max_marks > 0 THEN qwm.max_marks END,
                                          NULLIF(CAST(pm.total_mark AS NUMERIC), 0),
                                          CASE WHEN s.marks_per_question > 0 THEN s.marks_per_question END) > 0
                                 AND qwm.marks < COALESCE(CASE WHEN qwm.max_marks > 0 THEN qwm.max_marks END,
                                          NULLIF(CAST(pm.total_mark AS NUMERIC), 0),
                                          CASE WHEN s.marks_per_question > 0 THEN s.marks_per_question END)
                            THEN 'PARTIAL_CORRECT'
                            ELSE 'CORRECT'
                        END
                        ELSE qwm.status
                    END AS status
                FROM question_wise_marks qwm
                LEFT JOIN section s ON s.id = qwm.section_id
                LEFT JOIN LATERAL (
                    -- A regex, not a jsonb cast, so one malformed marking_json cannot fail the report.
                    SELECT substring(m.marking_json FROM '"totalMark"\\s*:\\s*"?\\s*([0-9]+(?:\\.[0-9]+)?)') AS total_mark
                    FROM question_assessment_section_mapping m
                    WHERE m.question_id = qwm.question_id AND m.section_id = qwm.section_id
                    ORDER BY m.created_at DESC NULLS LAST
                    LIMIT 1
                ) pm ON TRUE
                WHERE qwm.attempt_id = :attemptId
            ),
            AttemptInformation AS (
                SELECT
                    attempt_id,
                    COUNT(*) FILTER (WHERE status = 'CORRECT') AS correct_count,
                    COUNT(*) FILTER (WHERE status = 'INCORRECT') AS wrong_count,
                    COUNT(*) FILTER (WHERE status = 'PARTIAL_CORRECT') AS partial_correct_count,
                    COUNT(*) FILTER (WHERE status IS NULL OR status = 'PENDING') AS skipped_count,
                    COALESCE(SUM(marks) FILTER (WHERE status = 'CORRECT'), 0) AS totalCorrectMarks,
                    COALESCE(SUM(marks) FILTER (WHERE status = 'INCORRECT'), 0) AS totalIncorrectMarks,
                    COALESCE(SUM(marks) FILTER (WHERE status = 'PARTIAL_CORRECT'), 0) AS totalPartialMarks
                FROM AttemptMarks
                GROUP BY attempt_id
            ),
            RankedWithTotal AS (
                SELECT
                    attemptId,
                    userId,
                    completionTimeInSeconds,
                    achievedMarks,
                    status,
                    startTime,
                    subjectId,
                    submitTime,
                    DENSE_RANK() OVER (ORDER BY achievedMarks DESC NULLS LAST, completionTimeInSeconds ASC NULLS LAST) AS rank,
                    (SELECT totalParticipants FROM TotalParticipants) AS totalParticipants
                FROM RankedAttempts
                WHERE rn = 1
            )
            SELECT
                tb.attemptId,
                tb.userId,
                tb.completionTimeInSeconds,
                tb.achievedMarks,
                tb.startTime,
                tb.subjectId,
                ROUND(CAST(100.0 * (1.0 - (CAST(tb.rank - 1 AS FLOAT) / NULLIF(tb.totalParticipants * 1.0, 0))) AS NUMERIC), 2) AS percentile,
                ai.correct_count AS correctAttempt,
                ai.wrong_count AS wrongAttempt,
                ai.partial_correct_count AS partialCorrectAttempt,
                ai.skipped_count AS skippedCount,
                ai.totalCorrectMarks,
                ai.totalIncorrectMarks,
                ai.totalPartialMarks,
                tb.rank,
                tb.submitTime
            FROM RankedWithTotal tb
            LEFT JOIN AttemptInformation ai ON tb.attemptId = ai.attempt_id
            WHERE tb.attemptId = :attemptId
            ORDER BY tb.achievedMarks DESC, tb.completionTimeInSeconds ASC;
            """, nativeQuery = true)
    ParticipantsQuestionOverallDetailDto findParticipantsQuestionOverallDetails(@Param("assessmentId") String assessmentId,
                                                                                @Param("instituteId") String instituteId,
                                                                                @Param("attemptId") String attemptId,
                                                                                @Param("releasedOnly") boolean releasedOnly);

    /** section_id, average, highest, correct answers and answers of the counted attempts. */
    @Query(value = """
            SELECT
                answers.section_id AS sectionId,
                AVG(answers.total_marks) AS avgMarks,
                MAX(answers.total_marks) AS maxMarks,
                SUM(CASE WHEN answers.status = 'CORRECT' THEN 1 ELSE 0 END) AS totalCorrect,
                COUNT(*) AS totalQuestions
            FROM (
                SELECT qwm.section_id, qwm.status,
                       SUM(qwm.marks) OVER (PARTITION BY qwm.attempt_id, qwm.section_id) AS total_marks
                FROM question_wise_marks qwm
                JOIN student_attempt sa ON sa.id = qwm.attempt_id
                JOIN assessment_user_registration aur ON aur.id = sa.registration_id
                WHERE aur.assessment_id = :assessmentId
                AND aur.institute_id = :instituteId
                AND sa.status = 'ENDED'
                AND sa.report_release_status IS DISTINCT FROM 'PENDING'
                AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')
                AND qwm.section_id IN (:sectionIds)
            ) answers
            GROUP BY answers.section_id
            """, nativeQuery = true)
    List<Object[]> findSectionWiseAggregation(@Param("assessmentId") String assessmentId,
                                              @Param("instituteId") String instituteId,
                                              @Param("sectionIds") List<String> sectionIds,
                                              @Param("releasedOnly") boolean releasedOnly);

    /** attempt_id, section_id, question_id, marks, attempt total of the counted attempts. */
    @Query(value = """
            SELECT qwm.attempt_id, qwm.section_id, qwm.question_id, qwm.marks, sa.total_marks
            FROM question_wise_marks qwm
            JOIN student_attempt sa ON sa.id = qwm.attempt_id
            JOIN assessment_user_registration aur ON aur.id = sa.registration_id
            WHERE aur.assessment_id = :assessmentId
            AND aur.institute_id = :instituteId
            AND sa.status = 'ENDED'
            AND sa.report_release_status IS DISTINCT FROM 'PENDING'
            AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')
            AND qwm.section_id IN (:sectionIds)
            """, nativeQuery = true)
    List<Object[]> findSectionAnswerMarks(@Param("assessmentId") String assessmentId,
                                          @Param("instituteId") String instituteId,
                                          @Param("sectionIds") List<String> sectionIds,
                                          @Param("releasedOnly") boolean releasedOnly);

    /**
     * question_id and stored response of every answer of the counted attempts. {@code OFFSET 0}
     * keeps the inner part a step of its own, which runs once for each registration of the test: it
     * finds the registration's attempts through {@code idx_sa_registration} (V25) and their answers
     * through {@code idx_qwm_attempt} (V34). Without the first index every registration costs a read
     * of the whole table of attempts.
     */
    @Query(value = """
            SELECT answers.question_id AS questionId, answers.response_json AS responseJson
            FROM assessment_user_registration aur
            CROSS JOIN LATERAL (
                SELECT qwm.assessment_id, qwm.question_id, qwm.response_json
                FROM student_attempt sa
                JOIN question_wise_marks qwm ON qwm.attempt_id = sa.id
                WHERE sa.registration_id = aur.id
                AND sa.status = 'ENDED'
                AND sa.report_release_status IS DISTINCT FROM 'PENDING'
                AND (:releasedOnly = FALSE OR sa.report_release_status = 'RELEASED')
                OFFSET 0
            ) answers
            WHERE aur.assessment_id = :assessmentId
            AND answers.assessment_id = :assessmentId
            AND answers.response_json IS NOT NULL
            """, nativeQuery = true)
    List<Object[]> findOptionResponsesByAssessmentId(@Param("assessmentId") String assessmentId,
                                                     @Param("releasedOnly") boolean releasedOnly);
}
