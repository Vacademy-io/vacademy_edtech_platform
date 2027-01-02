package vacademy.io.assessment_service.features.assessment.repository;

import jakarta.persistence.QueryHint;
import org.hibernate.jpa.HibernateHints;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The text of the statement that saves an attempt that ended without a hand-in, for a build
 * without a database; HandedInPaperDbTest runs it.
 */
class StudentAttemptUntilHandedInQueryTest {

    private static Method method(String name) throws NoSuchMethodException {
        return StudentAttemptRepository.class.getMethod(name, String.class, String.class, Date.class, Date.class);
    }

    private static String text(String name) throws NoSuchMethodException {
        return method(name).getAnnotation(Query.class).value().trim().replaceAll("\\s+", " ");
    }

    @Test
    void itFindsItsAttemptOnlyWhileNothingWasHandedIn() throws Exception {
        assertThat(text("updatePaperUntilHandedIn"))
                .endsWith(" WHERE a.id = :id AND a.submitTime IS NULL")
                .containsOnlyOnce("WHERE")
                .doesNotContain("a.status");
    }

    @Test
    void itSetsWhatTheSaveOfARunningAttemptSets() throws Exception {
        String saved = text("updatePaperUntilHandedIn").replaceAll(" WHERE .*$", "");
        assertThat(saved).isEqualTo(text("updatePaperWhileRunning").replaceAll(" WHERE .*$", ""))
                .isEqualTo("UPDATE StudentAttempt a SET a.attemptData = :attemptData, "
                        + "a.serverLastSync = :serverLastSync, a.clientLastSync = :clientLastSync");
    }

    @Test
    void theSessionWritesNothingOfItsOwnAheadOfIt() throws Exception {
        Method update = method("updatePaperUntilHandedIn");
        assertThat(update.getAnnotation(QueryHints.class).value()).extracting(QueryHint::name, QueryHint::value)
                .containsExactly(tuple(HibernateHints.HINT_FLUSH_MODE, "COMMIT"));
        assertThat(update.isAnnotationPresent(Modifying.class)).isTrue();
        assertThat(update.isAnnotationPresent(Transactional.class)).isTrue();
    }
}
