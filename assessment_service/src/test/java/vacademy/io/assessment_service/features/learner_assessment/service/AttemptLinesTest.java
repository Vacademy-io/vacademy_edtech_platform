package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The marker lines of the attempt routes are written once per key within ten minutes, from a
 * structure that holds a bounded number of keys, and carry ids and fixed words only.
 */
class AttemptLinesTest {

    private final AtomicLong nanos = new AtomicLong(1_000_000_000_000L);
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(AttemptLines.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
        RequestContextHolder.resetRequestAttributes();
    }

    private AttemptLines.Limiter limiter(int maxKeys) {
        return new AttemptLines.Limiter(maxKeys, Duration.ofMinutes(10), nanos::get);
    }

    private void pass(Duration time) {
        nanos.addAndGet(time.toNanos());
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void aKeyIsWrittenOnceWithinTenMinutes() {
        AttemptLines.Limiter limiter = limiter(100);
        assertThat(limiter.first("update|attempt-1|neither")).isTrue();
        assertThat(limiter.first("update|attempt-1|neither")).isFalse();
        pass(Duration.ofMinutes(9).plusSeconds(59));
        assertThat(limiter.first("update|attempt-1|neither")).isFalse();
        pass(Duration.ofSeconds(2));
        assertThat(limiter.first("update|attempt-1|neither")).isTrue();
        assertThat(limiter.first("update|attempt-1|neither")).isFalse();
    }

    @Test
    void theWindowStartsAtTheLineThatWasWrittenNotAtTheRepeats() {
        AttemptLines.Limiter limiter = limiter(100);
        assertThat(limiter.first("k")).isTrue();
        for (int minute = 1; minute <= 9; minute++) {
            pass(Duration.ofMinutes(1));
            assertThat(limiter.first("k")).as("minute " + minute).isFalse();
        }
        pass(Duration.ofSeconds(61));
        assertThat(limiter.first("k")).isTrue();
    }

    @Test
    void everyAttemptRouteAndReasonHasItsOwnLine() {
        AttemptLines.Limiter limiter = limiter(100);
        for (String key : List.of("update|attempt-1|neither", "submit|attempt-1|neither", "update|attempt-2|neither",
                "update|attempt-1|name_own_row")) {
            assertThat(limiter.first(key)).as(key).isTrue();
            assertThat(limiter.first(key)).as(key).isFalse();
        }
    }

    @Test
    void theDefaultHoldsFiftyThousandKeysForTenMinutes() {
        assertThat(AttemptLines.Limiter.MAX_KEYS).isEqualTo(50_000);
        assertThat(AttemptLines.Limiter.WINDOW).isEqualTo(Duration.ofMinutes(10));
        AttemptLines.Limiter limiter = new AttemptLines.Limiter();
        assertThat(limiter.first("k")).isTrue();
        assertThat(limiter.first("k")).isFalse();
    }

    @Test
    void whenFullTheLinesOfFurtherKeysAreLeftOutAndTheLogSaysSoOnce() {
        AttemptLines.Limiter limiter = limiter(3);
        assertThat(limiter.first("a")).isTrue();
        assertThat(limiter.first("b")).isTrue();
        assertThat(limiter.first("c")).isTrue();
        assertThat(lines()).isEmpty();

        assertThat(limiter.first("d")).isFalse();
        assertThat(limiter.first("e")).isFalse();
        pass(Duration.ofMinutes(5));
        assertThat(limiter.first("d")).isFalse();
        // A key that is held never comes back while it is held, full or not.
        assertThat(limiter.first("a")).isFalse();
        assertThat(lines()).containsExactly("ATTEMPT_LINES_LEFT_OUT held=3 window_minutes=10");

        // The held keys run out; their place is free again and nothing more is said.
        pass(Duration.ofMinutes(5).plusSeconds(1));
        assertThat(limiter.first("d")).isTrue();
        assertThat(limiter.first("e")).isTrue();
        assertThat(limiter.first("a")).isTrue();
        assertThat(lines()).containsExactly("ATTEMPT_LINES_LEFT_OUT held=3 window_minutes=10");

        // Full again, more than a window after the first notice: it is said once more.
        assertThat(limiter.first("f")).isFalse();
        assertThat(limiter.first("g")).isFalse();
        assertThat(lines()).containsExactly("ATTEMPT_LINES_LEFT_OUT held=3 window_minutes=10",
                "ATTEMPT_LINES_LEFT_OUT held=3 window_minutes=10");
    }

    @Test
    void theCountOfRepeatsWorksTheSameWayAndHasANoticeOfItsOwn() {
        AttemptLines.Limiter repeats = AttemptLines.Limiter.forRepeats(2, Duration.ofMinutes(10), nanos::get);
        assertThat(repeats.first("attempt-1")).isTrue();
        assertThat(repeats.first("attempt-1")).isFalse();
        assertThat(repeats.first("attempt-2")).isTrue();
        assertThat(lines()).isEmpty();

        assertThat(repeats.first("attempt-3")).isFalse();
        assertThat(repeats.first("attempt-4")).isFalse();
        assertThat(lines()).containsExactly("ATTEMPT_REPEATS_LEFT_OUT held=2 window_minutes=10");

        pass(Duration.ofMinutes(10).plusSeconds(1));
        assertThat(repeats.first("attempt-1")).isTrue();
        assertThat(repeats.first("attempt-3")).isTrue();
        assertThat(lines()).hasSize(1);
    }

    @Test
    void withRoomTheSameKeysAreAllWritten() {
        AttemptLines.Limiter limiter = limiter(4);
        for (String key : List.of("a", "b", "c", "d")) {
            assertThat(limiter.first(key)).as(key).isTrue();
        }
        assertThat(lines()).isEmpty();
    }

    @Test
    void manyRequestsAtOnceWriteAKeyOnceAndNeverHoldMoreThanTheLimitAllows() throws Exception {
        int threads = 16;
        AttemptLines.Limiter shared = limiter(1_000);
        AttemptLines.Limiter small = limiter(50);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<int[]>> results = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                results.add(pool.submit(() -> {
                    start.await();
                    int same = 0;
                    int distinct = 0;
                    for (int i = 0; i < 500; i++) {
                        same += shared.first("the-same-key") ? 1 : 0;
                        distinct += small.first("key-" + i) ? 1 : 0;
                    }
                    return new int[] {same, distinct};
                }));
            }
            start.countDown();
            int same = 0;
            int distinct = 0;
            for (Future<int[]> result : results) {
                int[] counted = result.get(30, TimeUnit.SECONDS);
                same += counted[0];
                distinct += counted[1];
            }
            assertThat(same).isEqualTo(1);
            // 500 keys were offered by every thread; the limit of 50 may be passed only by the
            // requests that were adding a key at the same moment.
            assertThat(distinct).isBetween(50, 50 + threads);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void anIdIsWrittenAsAnIdOrNotAtAll() {
        Map<String, String> written = new LinkedHashMap<>();
        written.put("aaaaaaaa-0000-4000-8000-00000000000a", "aaaaaaaa-0000-4000-8000-00000000000a");
        written.put("u-1", "u-1");
        written.put("status_update", "status_update");
        written.put("", "-");
        written.put("  ", "-");
        written.put("someone@example.com", "invalid");
        written.put("two words", "invalid");
        written.put("line\nbreak", "invalid");
        written.put("x".repeat(65), "invalid");
        written.forEach((given, expected) -> assertThat(AttemptLines.id(given)).as(given).isEqualTo(expected));
        assertThat(AttemptLines.id(null)).isEqualTo("-");
        assertThat(AttemptLines.idOrNone(null)).isEqualTo("none");
        assertThat(AttemptLines.idOrNone(" ")).isEqualTo("none");
        assertThat(AttemptLines.idOrNone("u-1")).isEqualTo("u-1");
        assertThat(AttemptLines.idOrNone("someone@example.com")).isEqualTo("invalid");
    }

    @Test
    void theKindOfClientIsOneFixedWord() {
        Map<String, String> words = new LinkedHashMap<>();
        words.put("Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A; wv) AppleWebKit/537.36 (KHTML, like Gecko)"
                + " Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36", "android_webview");
        words.put("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko)"
                + " Chrome/116.0.0.0 Mobile Safari/537.36", "android_browser");
        words.put("Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko)"
                + " Mobile/15E148", "ios_webview");
        words.put("Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko)"
                + " Version/16.6 Mobile/15E148 Safari/604.1", "ios_browser");
        words.put("Mozilla/5.0 (iPad; CPU OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko)"
                + " Mobile/15E148", "ios_webview");
        words.put("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko)"
                + " learner-app/1.0.0 Chrome/120.0.0.0 Electron/28.0.0 Safari/537.36", "electron");
        words.put("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko)"
                + " Chrome/120.0.0.0 Safari/537.36", "browser");
        words.put("k6/0.49.0 (https://k6.io/)", "other");
        words.put("someone@example.com wrote this\nsecond line", "other");
        words.put(" ", "none");
        words.put("x".repeat(600) + "Electron/", "other");
        words.forEach((agent, word) -> {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader("User-Agent", agent);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            assertThat(AttemptLines.app()).as(agent).isEqualTo(word);
        });
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        assertThat(AttemptLines.app()).isEqualTo("none");
    }

    @Test
    void outsideARequestThereIsNoHeader() {
        assertThat(AttemptLines.header("clientId")).isNull();
        assertThat(AttemptLines.app()).isEqualTo("none");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", "inst-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThat(AttemptLines.header("clientId")).isEqualTo("inst-1");
    }
}
