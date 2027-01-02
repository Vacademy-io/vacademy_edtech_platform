package vacademy.io.notification_service.features.send.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BulkEmailLanesTest {

    private static final String STUDENT_BULK = "STUDENT_MANAGEMENT_BULK_EMAIL";

    @Test
    void aSmallSendQueuedAfterABigOneDoesNotWaitForAllOfItsParts() throws Exception {
        BulkEmailLanes lanes = new BulkEmailLanes(600_000, 600_000, 1);
        List<String> order = new CopyOnWriteArrayList<>();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch allDone = new CountDownLatch(5);

        lanes.submit("inst", STUDENT_BULK, "big", "big-0", () -> {
            await(release);
            order.add("big-0");
            allDone.countDown();
        });
        for (int i = 1; i <= 3; i++) {
            String id = "big-" + i;
            lanes.submit("inst", STUDENT_BULK, "big", id, () -> {
                order.add(id);
                allDone.countDown();
            });
        }
        lanes.submit("inst", STUDENT_BULK, "small", "small-0", () -> {
            order.add("small-0");
            allDone.countDown();
        });
        release.countDown();

        assertThat(allDone.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(order).containsExactly("big-0", "big-1", "small-0", "big-2", "big-3");
    }

    @Test
    void workflowMailIsNotHeldBackByTheSameInstitutesBlast() {
        BulkEmailLanes lanes = new BulkEmailLanes(60, 600_000, 3);
        lanes.acquire("inst", STUDENT_BULK, 60); // the blast has used the next minute of its budget

        long started = System.nanoTime();
        lanes.acquire("inst", "WORKFLOW", 1);
        assertThat(elapsedMs(started)).isLessThan(300);
    }

    @Test
    void institutesShareThePlatformBudget() {
        BulkEmailLanes lanes = new BulkEmailLanes(600_000, 600, 3); // platform: 10 a second
        lanes.acquire("inst-a", STUDENT_BULK, 10);

        long started = System.nanoTime();
        lanes.acquire("inst-b", "AUDIENCE", 1);
        assertThat(elapsedMs(started)).isGreaterThanOrEqualTo(700);
    }

    @Test
    void workflowMailIsOutsideThePlatformBudget() {
        BulkEmailLanes lanes = new BulkEmailLanes(600_000, 600, 3);
        lanes.acquire("inst-a", STUDENT_BULK, 10);

        long started = System.nanoTime();
        lanes.acquire("inst-b", "WORKFLOW", 1);
        assertThat(elapsedMs(started)).isLessThan(300);
    }

    @Test
    void onlyAdminBlastsAreBlasts() {
        assertThat(BulkEmailLanes.isBlast(STUDENT_BULK)).isTrue();
        assertThat(BulkEmailLanes.isBlast("AUDIENCE")).isTrue();
        assertThat(BulkEmailLanes.isBlast("WORKFLOW")).isFalse();
        assertThat(BulkEmailLanes.isBlast(null)).isFalse();
    }

    @Test
    void theSameBatchIsQueuedOnlyOnce() {
        BulkEmailLanes lanes = new BulkEmailLanes(600_000, 600_000, 1);
        CountDownLatch release = new CountDownLatch(1);
        assertThat(lanes.submit("inst", STUDENT_BULK, null, "b1", () -> await(release))).isTrue();
        assertThat(lanes.submit("inst", STUDENT_BULK, null, "b1", () -> { })).isFalse();
        assertThat(lanes.isPending("b1")).isTrue();
        release.countDown();
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
