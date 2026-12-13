package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter.Mode;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LoginAttemptLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private LoginAttemptLimiter limiter(Mode mode) {
        return new LoginAttemptLimiter(mode, 10, Duration.ofMinutes(15), Duration.ofMinutes(15), now::get);
    }

    private static void fail(LoginAttemptLimiter limiter, String user, int times) {
        for (int i = 0; i < times; i++) {
            limiter.checkAllowed(user);
            limiter.recordFailure(user);
        }
    }

    @Test
    void enforceHoldsTheAccountAfterTenFailures() {
        LoginAttemptLimiter limiter = limiter(Mode.ENFORCE);
        fail(limiter, "priya", 9);
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
        limiter.recordFailure("priya");

        VacademyException refused = assertThrows(VacademyException.class, () -> limiter.checkAllowed("priya"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, refused.getStatus());
        assertEquals(LoginAttemptLimiter.REFUSED_MESSAGE, refused.getMessage());
    }

    @Test
    void logModeNeverRefuses() {
        LoginAttemptLimiter limiter = limiter(Mode.LOG);
        fail(limiter, "priya", 25);
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
    }

    @Test
    void offModeNeverRefuses() {
        LoginAttemptLimiter limiter = limiter(Mode.OFF);
        fail(limiter, "priya", 25);
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
    }

    @Test
    void holdEndsAfterFifteenMinutes() {
        LoginAttemptLimiter limiter = limiter(Mode.ENFORCE);
        fail(limiter, "priya", 10);
        assertThrows(VacademyException.class, () -> limiter.checkAllowed("priya"));

        now.addAndGet(Duration.ofMinutes(15).toMillis());
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
        // A fresh window: one more wrong password does not hold the account again.
        limiter.recordFailure("priya");
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
    }

    @Test
    void failuresOutsideTheWindowDoNotAddUp() {
        LoginAttemptLimiter limiter = limiter(Mode.ENFORCE);
        fail(limiter, "priya", 9);
        now.addAndGet(Duration.ofMinutes(16).toMillis());
        fail(limiter, "priya", 9);
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
    }

    @Test
    void successfulSignInClearsTheCount() {
        LoginAttemptLimiter limiter = limiter(Mode.ENFORCE);
        fail(limiter, "priya", 9);
        limiter.recordSuccess("priya");
        fail(limiter, "priya", 9);
        assertDoesNotThrow(() -> limiter.checkAllowed("priya"));
    }

    @Test
    void usernameIsNormalisedAndAccountsAreSeparate() {
        LoginAttemptLimiter limiter = limiter(Mode.ENFORCE);
        fail(limiter, " Priya@Example.com ", 10);
        assertThrows(VacademyException.class, () -> limiter.checkAllowed("priya@example.com"));
        assertDoesNotThrow(() -> limiter.checkAllowed("ravi@example.com"));
    }

    @Test
    void blankUsernameIsIgnored() {
        LoginAttemptLimiter limiter = limiter(Mode.ENFORCE);
        fail(limiter, "", 20);
        fail(limiter, null, 20);
        assertDoesNotThrow(() -> limiter.checkAllowed(""));
        assertDoesNotThrow(() -> limiter.checkAllowed(null));
    }

    @Test
    void modeDefaultsToLog() {
        assertEquals(Mode.LOG, LoginAttemptLimiter.parseMode(null));
        assertEquals(Mode.LOG, LoginAttemptLimiter.parseMode("something-else"));
        assertEquals(Mode.ENFORCE, LoginAttemptLimiter.parseMode(" Enforce "));
        assertEquals(Mode.OFF, LoginAttemptLimiter.parseMode("off"));
        assertEquals(Mode.LOG, new LoginAttemptLimiter("log", 10, 15, 15).mode());
    }

    @Test
    void logTagDoesNotContainTheUsername() {
        String tag = LoginAttemptLimiter.hash("priya@example.com");
        assertEquals(12, tag.length());
        assertFalse(tag.contains("priya"));
    }
}
