package vacademy.io.admin_core_service.features.learner_quiz.repository;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.learner_tracking.entity.ActivityLog;

import java.util.List;
import java.util.Optional;

/**
 * Reads for the side-by-side quiz translation. Read-only native queries; the entity
 * type only satisfies Spring Data.
 */
public interface QuizTranslationRepository extends Repository<ActivityLog, String> {

    @Query(value = """
            SELECT q.id AS quizId,
                   q.show_translation AS showTranslation
            FROM slide s
            JOIN quiz_slide q ON q.id = s.source_id
            WHERE s.id = :slideId
              AND s.source_type = 'QUIZ'
            """, nativeQuery = true)
    Optional<QuizTranslationTargetRow> findQuizBySlideId(@Param("slideId") String slideId);

    @Query(value = """
            SELECT ps.package_id
            FROM package_session ps
            WHERE ps.id = :packageSessionId
            """, nativeQuery = true)
    Optional<String> findPackageIdOfSession(@Param("packageSessionId") String packageSessionId);

    /**
     * The published translations of the texts a learner reads in the quiz: its description,
     * each live question and passage, and each option. Explanations are left out, so
     * nothing here says which answer is right before the learner answers.
     */
    @Query(value = """
            WITH refs AS (
                SELECT qs.description AS rid
                FROM quiz_slide qs
                WHERE qs.id = :quizId
                UNION
                SELECT unnest(ARRAY[q.text_id, q.parent_rich_text_id])
                FROM quiz_slide_question q
                WHERE q.quiz_slide_id = :quizId
                  AND q.status = 'ACTIVE'
                UNION
                SELECT o.text_id
                FROM quiz_slide_question q
                JOIN quiz_slide_question_options o ON o.quiz_slide_question_id = q.id
                WHERE q.quiz_slide_id = :quizId
                  AND q.status = 'ACTIVE'
            )
            SELECT rt.id AS richTextId,
                   rt.content AS sourceContent,
                   rtt.content AS translatedContent
            FROM refs
            JOIN rich_text_data rt ON rt.id = refs.rid
            JOIN rich_text_translation rtt ON rtt.rich_text_id = rt.id
                 AND rtt.locale = :locale
                 AND rtt.state IN ('PUBLISHED', 'STALE')
            """, nativeQuery = true)
    List<QuizTextTranslationRow> findQuizTextTranslations(@Param("quizId") String quizId,
            @Param("locale") String locale);

    interface QuizTranslationTargetRow {
        String getQuizId();

        Boolean getShowTranslation();
    }

    interface QuizTextTranslationRow {
        String getRichTextId();

        /** The original text (the slide list may show the learner a translation in its place). */
        String getSourceContent();

        String getTranslatedContent();
    }
}
