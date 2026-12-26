package vacademy.io.assessment_service.features.assessment.repository;

import jakarta.persistence.QueryHint;
import org.hibernate.jpa.HibernateHints;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The texts of the statements that work beside the learner, for a build without a database;
 * StudentAttemptWhileRunningDbTest runs them.
 */
class StudentAttemptWhileRunningQueriesTest {

    private static Method method(String name) {
        List<Method> named = Arrays.stream(StudentAttemptRepository.class.getMethods()).filter(m -> m.getName().equals(name)).toList();
        assertThat(named).as(name).hasSize(1);
        return named.get(0);
    }

    private static String text(String name) {
        return method(name).getAnnotation(Query.class).value().trim().replaceAll("\\s+", " ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"updatePaperWhileRunning", "updateTotalsWhileRunning"})
    void anUpdateFindsItsAttemptOnlyWhileItIsRunning(String name) {
        assertThat(text(name)).startsWith("UPDATE StudentAttempt a SET ")
                .endsWith(" WHERE a.id = :id AND a.submitTime IS NULL AND a.status <> 'ENDED'")
                .containsOnlyOnce("WHERE");
    }

    @Test
    void theLockIsARowLockThatWaitsAndFindsItsAttemptOnlyWhileItIsRunning() {
        assertThat(text("lockWhileRunning")).startsWith("SELECT ")
                .endsWith(" FROM student_attempt WHERE id = :id AND submit_time IS NULL AND status <> 'ENDED' FOR UPDATE")
                .contains("max_time AS maxTime", "start_time AS startTime", "server_last_sync AS serverLastSync");
        assertThat(method("lockWhileRunning").getAnnotation(Query.class).nativeQuery()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"updatePaperWhileRunning", "updateTotalsWhileRunning", "lockWhileRunning"})
    void theSessionWritesNothingOfItsOwnAheadOfIt(String name) {
        assertThat(method(name).getAnnotation(QueryHints.class).value()).extracting(QueryHint::name, QueryHint::value)
                .containsExactly(tuple(HibernateHints.HINT_FLUSH_MODE, "COMMIT"));
    }
}
