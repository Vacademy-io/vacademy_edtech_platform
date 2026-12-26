package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.entity.Assessment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static vacademy.io.assessment_service.features.learner_assessment.service.ReportRuleFixtures.NEXT_WEEK;

/**
 * The methods of {@link LearnerReportService} that the staff screens, the release of results, the
 * bulk export and the internal student analysis share with the learner routes: no rule of the
 * learner routes takes part in them, whatever its mode and whatever the state of the attempt.
 */
class SharedReportMethodsTest extends LearnerReportRoutesSupport {

    @FunctionalInterface
    private interface Shared {
        Object on(LearnerReportService service);
    }

    private static Map<String, Shared> shared() {
        Map<String, Shared> shared = new LinkedHashMap<>();
        shared.put("buildComparisonData", s -> s.buildComparisonData(USER, TEST, ATTEMPT, B));
        shared.put("loadClassContext", s -> s.loadClassContext(TEST, B));
        shared.put("loadStructuralData", s -> s.loadStructuralData(TEST, B).sectionAggregation());
        shared.put("buildComparisonFromContext", s -> s.buildComparisonFromContext(s.loadClassContext(TEST, B), ATTEMPT, USER));
        shared.put("computeOptionDistribution", s -> s.computeOptionDistribution(TEST));
        return shared;
    }

    @Test
    void theyAnswerAsTodayFromTodaysQueriesInEveryMode() throws Exception {
        classFigures();
        ObjectMapper json = new ObjectMapper();
        // A test another institute than the one named owns, released by hand, still running.
        Assessment test = ReportRuleFixtures.assessment(TEST, "EXAM", "MANUAL", NEXT_WEEK);
        for (String[] state : new String[][] {{"LIVE", null}, {"ENDED", "PENDING"}, {"ENDED", null}, {"ENDED", "RELEASED"}}) {
            ownAttempt(test, A, state[0], state[1]);
            for (Map.Entry<String, Shared> method : shared().entrySet()) {
                forget();
                String today = json.writeValueAsString(method.getValue().on(service("off", "off", "off")));
                List<String> askedToday = asked();
                assertThat(askedToday).as(method.getKey()).isNotEmpty();
                for (String mode : new String[] {"log", "enforce"}) {
                    String what = mode + " " + method.getKey() + " " + List.of(state[0], String.valueOf(state[1]));
                    forget();
                    LearnerReportService service = service(mode, mode, mode);
                    lines.clear();
                    assertThat(json.writeValueAsString(method.getValue().on(service))).as(what).isEqualTo(today);
                    assertThat(asked()).as(what).isEqualTo(askedToday);
                    assertThat(releasedQueries()).as(what).isEmpty();
                    assertThat(reads()).as(what).isZero();
                    assertThat(lines.atLevel(Level.WARN)).as(what).isEmpty();
                }
            }
            // The learner's own routes over the same attempt do follow the rules.
            forget();
            String learnerAnswer = answer(COMPARISON, routes("enforce"), learner, ATTEMPT, B);
            if ("RELEASED".equals(state[1])) {
                assertThat(learnerAnswer).contains("\"total_participants\":" + ENDED_RELEASED);
                assertThat(releasedQueries()).isNotEmpty();
                assertThat(institutesUsed()).containsExactly(A);
            } else {
                assertThat(learnerAnswer).isEqualTo(NOT_RELEASED);
            }
        }
    }
}
