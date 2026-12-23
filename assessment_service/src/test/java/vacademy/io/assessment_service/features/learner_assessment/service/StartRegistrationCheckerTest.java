package vacademy.io.assessment_service.features.learner_assessment.service;

import ch.qos.logback.classic.spi.ILoggingEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import vacademy.io.common.tracing.RequestIds;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** When the checks of log mode run, and what becomes of those that find no room or meet the end of the service. */
class StartRegistrationCheckerTest {

    private final StartWorld world = new StartWorld().listen(StartRegistrationChecker.class);
    private final AtomicInteger made = new AtomicInteger();
    private StartRegistrationChecker checker = new StartRegistrationChecker();

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        MDC.clear();
        checker.stop();
        world.close();
    }

    @Test
    void itHasTwoThreadsFromTheStartRoomForAThousandChecksAndOneLineAMinute() {
        ThreadPoolExecutor threads = (ThreadPoolExecutor) ReflectionTestUtils.getField(checker, "threads");
        assertThat(threads.getPoolSize()).isEqualTo(2);
        assertThat(threads.getMaximumPoolSize()).isEqualTo(2);
        assertThat(threads.getQueue().remainingCapacity()).isEqualTo(1_000);
        assertThat(ReflectionTestUtils.getField(checker, "lineEveryMs")).isEqualTo(60_000L);
        // They do not keep the service running.
        CompletableFuture<Boolean> daemon = new CompletableFuture<>();
        checker.afterCommit(() -> daemon.complete(Thread.currentThread().isDaemon()));
        assertThat(daemon.completeOnTimeout(false, 10, TimeUnit.SECONDS).join()).isTrue();
    }

    @Test
    void aCheckIsHandedOverWhenTheTransactionHasCommittedAndNotAfterARollback() {
        for (int outcome : new int[] {TransactionSynchronization.STATUS_ROLLED_BACK, TransactionSynchronization.STATUS_UNKNOWN, TransactionSynchronization.STATUS_COMMITTED}) {
            TransactionSynchronizationManager.initSynchronization();
            checker.afterCommit(made::incrementAndGet);
            List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationUtils.invokeAfterCompletion(synchronizations, outcome);
        }
        // Without a transaction it is handed over at once.
        checker.afterCommit(made::incrementAndGet);
        checker.stop();
        assertThat(made).hasValue(2);
    }

    @Test
    void theCheckRunsWithTheIdOfTheRequest() {
        CompletableFuture<String> id = new CompletableFuture<>();
        MDC.put(RequestIds.MDC_KEY, "req-1");
        checker.afterCommit(() -> id.complete(RequestIds.current()));
        assertThat(id.completeOnTimeout("none", 10, TimeUnit.SECONDS).join()).isEqualTo("req-1");
    }

    @Test
    void aCheckThatFindsTheQueueFullIsDroppedAndOneLineSaysHowMany() throws Exception {
        checker.stop();
        checker = new StartRegistrationChecker(3, 1_000);
        CountDownLatch open = new CountDownLatch(1);
        CountDownLatch running = new CountDownLatch(2);
        for (int i = 0; i < 2; i++) {
            checker.afterCommit(() -> {
                running.countDown();
                await(open);
                made.incrementAndGet();
            });
        }
        assertThat(running.await(10, TimeUnit.SECONDS)).isTrue();
        // Nobody waits for the two that run: three are queued, seven are dropped.
        for (int i = 0; i < 10; i++) {
            checker.afterCommit(made::incrementAndGet);
        }
        Thread.sleep(500);
        checker.afterCommit(made::incrementAndGet);
        waitUntilTheLinesSay(7);
        checker.afterCommit(made::incrementAndGet);
        waitUntilTheLinesSay(9);
        assertThat(dropped()).isEqualTo(9);
        // One line for all that were dropped since the line before, and none sooner than a second after it.
        List<Long> times = world.log.list.stream().map(ILoggingEvent::getTimeStamp).toList();
        assertThat(times).hasSizeBetween(2, 3);
        for (int i = 1; i < times.size(); i++) {
            assertThat(times.get(i) - times.get(i - 1)).isGreaterThanOrEqualTo(900);
        }
        open.countDown();
        checker.stop();
        assertThat(made).hasValue(2 + 3);
        assertThat(dropped()).isEqualTo(9);
    }

    @Test
    void stoppingEndsWithinSecondsAndSaysHowManyChecksWereLeft() throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(2);
        for (int i = 0; i < 5; i++) {
            checker.afterCommit(() -> {
                await(never);
                interrupted.countDown();
            });
        }
        long from = System.nanoTime();
        checker.stop();
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)).isBetween(2_900L, 10_000L);
        assertThat(interrupted.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(world.written()).containsExactly("TEST_START_CHECKS_DROPPED count=3 mode=log");
    }

    /** How many checks were dropped, by the lines written so far. */
    private int dropped() {
        return world.written().stream().map(line -> line.replaceAll("^TEST_START_CHECKS_DROPPED count=(\\d+) mode=log$", "$1"))
                .mapToInt(Integer::parseInt).sum();
    }

    private void waitUntilTheLinesSay(int count) throws InterruptedException {
        for (int i = 0; i < 400 && dropped() < count; i++) {
            Thread.sleep(50);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
