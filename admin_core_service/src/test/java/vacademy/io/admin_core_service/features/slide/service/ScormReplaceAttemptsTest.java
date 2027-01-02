package vacademy.io.admin_core_service.features.slide.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.slide.entity.ScormLearnerProgress;
import vacademy.io.admin_core_service.features.slide.repository.ScormLearnerProgressRepository;

import java.sql.Timestamp;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * After "Replace file" every learner with saved state on the slide gets a fresh attempt, so the new
 * package does not resume from the old package's place and answers. Old attempts are kept.
 */
@ExtendWith(MockitoExtension.class)
class ScormReplaceAttemptsTest {

    private static final String SLIDE = "slide-1";

    @Mock
    private ScormLearnerProgressRepository repository;

    @InjectMocks
    private ScormTrackingService service;

    private static final Timestamp ANNA_LAST_ACTIVE = Timestamp.valueOf("2026-12-20 10:15:00");

    private static ScormLearnerProgress attempt(String user, Integer number, String suspendData, String completion) {
        ScormLearnerProgress p = new ScormLearnerProgress();
        p.setId(user + "-" + number);
        p.setUserId(user);
        p.setSlideId(SLIDE);
        p.setAttemptNumber(number);
        p.setCmiSuspendData(suspendData);
        p.setCompletionStatus(completion);
        return p;
    }

    @Test
    @DisplayName("Learners with saved state get attempt max+1; an attempt that never saved anything is left alone")
    @SuppressWarnings("unchecked")
    void newAttemptPerLearnerWithState() {
        ScormLearnerProgress annaLatest = attempt("anna", 2, "{\"q1\":\"2\"}", "incomplete");
        annaLatest.setUpdatedAt(ANNA_LAST_ACTIVE);
        when(repository.findBySlideId(SLIDE)).thenReturn(List.of(
                attempt("anna", 1, "{\"q1\":\"1\"}", "completed"),
                annaLatest,
                attempt("ben", 1, null, "not attempted"),
                attempt("cem", 1, null, "passed")));

        int started = service.startNewAttemptsForReplacedPackage(SLIDE);

        assertThat(started).isEqualTo(2);
        ArgumentCaptor<List<ScormLearnerProgress>> saved = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAllAndFlush(saved.capture());
        assertThat(saved.getValue())
                .extracting(ScormLearnerProgress::getUserId, ScormLearnerProgress::getAttemptNumber,
                        ScormLearnerProgress::getCompletionStatus, ScormLearnerProgress::getCmiSuspendData)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("anna", 3, "not attempted", null),
                        org.assertj.core.groups.Tuple.tuple("cem", 2, "not attempted", null));
        assertThat(saved.getValue()).allSatisfy(p -> {
            assertThat(p.getSlideId()).isEqualTo(SLIDE);
            assertThat(p.getId()).isNotBlank();
        });
        // Activity Stats must not show Anna as active "now": her new attempt keeps her last-active time.
        String annaNewId = saved.getValue().stream().filter(p -> p.getUserId().equals("anna")).findFirst()
                .orElseThrow().getId();
        verify(repository).setUpdatedAt(annaNewId, ANNA_LAST_ACTIVE);
    }

    @Test
    @DisplayName("Nobody to restart: nothing is written")
    void nothingToRestart() {
        when(repository.findBySlideId(SLIDE)).thenReturn(List.of(attempt("ben", 1, "", "not attempted")));

        assertThat(service.startNewAttemptsForReplacedPackage(SLIDE)).isZero();
        verify(repository, never()).saveAllAndFlush(anyList());
    }
}
