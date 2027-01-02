package vacademy.io.auth_service.feature.login_link.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.auth_service.feature.login_link.repository.LearnerLoginCodeRepository;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LoginCodeCleanupTest {

    private final LearnerLoginCodeRepository repository = mock(LearnerLoginCodeRepository.class);
    private final LoginCodeCleanup cleanup = new LoginCodeCleanup(repository, 7);

    @Test
    void deletesInBatchesOnlyWhatExpiredAWeekAgo() {
        when(repository.deleteExpiredBefore(any(), anyInt())).thenReturn(LoginCodeCleanup.BATCH, 12);
        assertEquals(LoginCodeCleanup.BATCH + 12, cleanup.run());
        ArgumentCaptor<Instant> before = ArgumentCaptor.forClass(Instant.class);
        verify(repository, times(2)).deleteExpiredBefore(before.capture(), anyInt());
        assertTrue(Duration.between(before.getValue(), Instant.now()).compareTo(Duration.ofDays(7)) >= 0);
    }

    @Test
    void aFailureDoesNotStopLaterRuns() {
        when(repository.deleteExpiredBefore(any(), anyInt())).thenThrow(new IllegalStateException("db"));
        assertEquals(0, cleanup.run());
    }
}
