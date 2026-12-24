package vacademy.io.admin_core_service.features.student_analysis.service.aggregation.collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_tracking.entity.ActivityLog;
import vacademy.io.admin_core_service.features.learner_tracking.repository.ActivityLogRepository;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.LearningInsightsSection;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The learner Progress Report's "Topics and thinking skills" section is built from the per-quiz AI
 * analysis. A quiz where the learner got one grammar topic entirely wrong must come out of it as a
 * named topic at 0% with its misconceptions, so the report can say what to review.
 */
class LearningInsightsCollectorTest {

    private static final String QUIZ_ANALYSIS = """
            {
              "performance_analysis": "All cause questions right, all time questions wrong.",
              "topic_analysis": [
                {"topic": "Expressing cause", "questions_count": 4, "correct": 4, "accuracy": 100,
                 "avg_time_seconds": 5, "mastery_level": "Expert"},
                {"topic": "Expressing time", "questions_count": 4, "correct": 0, "accuracy": 0,
                 "avg_time_seconds": 5, "mastery_level": "Beginner"}
              ],
              "misconception_analysis": [
                {"question_summary": "Narrative time word", "student_answer": "demain",
                 "correct_answer": "le lendemain",
                 "misconception": "Used demain (from today) inside a past story.",
                 "remediation": "In a past story use le lendemain and la veille."}
              ]
            }
            """;

    @Test
    void namesTheTopicTheLearnerGotEntirelyWrong() {
        ActivityLogRepository repo = mock(ActivityLogRepository.class);
        ActivityLog log = new ActivityLog();
        log.setProcessedJson(QUIZ_ANALYSIS);
        when(repo.findAllProcessedLogsForInsights(eq("learner-1"), any(), any())).thenReturn(List.of(log));

        LearningInsightsSection section = new LearningInsightsCollector(repo, new ObjectMapper())
                .collect("learner-1", LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 22));

        assertThat(section.isAvailable()).isTrue();
        LearningInsightsSection.TopicMastery time = section.getTopicMastery().stream()
                .filter(t -> "Expressing time".equals(t.getTopic()))
                .findFirst().orElseThrow();
        assertThat(time.getQuestions()).isEqualTo(4);
        assertThat(time.getCorrect()).isZero();
        assertThat(time.getAccuracy()).isZero();
        assertThat(section.getMisconceptions())
                .anySatisfy(m -> assertThat(m.getRemediation()).contains("le lendemain"));
    }
}
