package vacademy.io.auth_service.feature.admin_core_service.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.LearnerLoginGrantClient.Grants;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LearnerLoginGrantClientTest {

    private final InternalClientUtils http = mock(InternalClientUtils.class);
    private final LearnerLoginGrantClient client = new LearnerLoginGrantClient(http);
    private final AtomicLong now = new AtomicLong(1_000_000L);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(client, "clock", (LongSupplier) now::get);
    }

    private void answers(String body) {
        when(http.makeHmacRequest(any(), any(), any(), any(), any())).thenReturn(ResponseEntity.ok(body));
    }

    private void fails() {
        when(http.makeHmacRequest(any(), any(), any(), any(), any())).thenThrow(new RuntimeException("down"));
    }

    @Test
    void theAnswerIsReadAndKeptForAMinute() {
        answers("{\"teacher\":[\"view\"],\"roles\":{\"r1\":[\"portal\",\"edit\"],\"r2\":[]}}");
        Grants expected = new Grants(Set.of("view"), Map.of("r1", Set.of("portal", "edit"), "r2", Set.of()));
        assertEquals(expected, client.of("a"));
        now.addAndGet(59_000);
        assertEquals(expected, client.of("a"));
        verify(http, times(1)).makeHmacRequest(any(), any(), any(), any(), any());
        now.addAndGet(1_000);
        client.of("a");
        verify(http, times(2)).makeHmacRequest(any(), any(), any(), any(), any());
    }

    @Test
    void withoutAnAnswerNothingIsAllowed() {
        fails();
        assertEquals(Grants.NONE, client.of("a"));
        for (String body : new String[] {"{}", "[]", "not json", "{\"teacher\":\"view\",\"roles\":{}}"}) {
            org.mockito.Mockito.reset(http);
            answers(body);
            now.addAndGet(10_000);
            assertEquals(Grants.NONE, client.of("a"), body);
        }
    }

    @Test
    void theLastAnswerIsUsedForTenMinutesAtMost() {
        answers("{\"teacher\":[\"view\"],\"roles\":{}}");
        Grants last = client.of("a");
        org.mockito.Mockito.reset(http);
        fails();
        for (int i = 0; i < 9; i++) {
            now.addAndGet(60_000);
            assertEquals(last, client.of("a"));
        }
        now.addAndGet(60_000);
        assertEquals(Grants.NONE, client.of("a"));
        now.addAndGet(60_000);
        assertEquals(Grants.NONE, client.of("a"));
    }

    @Test
    void aSlowAnswerIsAskedForOnceIsNotWaitedForAndServesLater() throws Exception {
        CountDownLatch slow = new CountDownLatch(1);
        when(http.makeHmacRequest(any(), any(), any(), any(), any())).thenAnswer(call -> {
            slow.await(20, TimeUnit.SECONDS);
            return ResponseEntity.ok("{\"teacher\":[\"view\"],\"roles\":{}}");
        });
        long started = System.nanoTime();
        List<CompletableFuture<Grants>> requests = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            requests.add(CompletableFuture.supplyAsync(() -> client.of("a"), work -> new Thread(work).start()));
        }
        for (CompletableFuture<Grants> request : requests) {
            assertEquals(Grants.NONE, request.get(10, TimeUnit.SECONDS));
        }
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 8);
        verify(http, times(1)).makeHmacRequest(any(), any(), any(), any(), any());

        slow.countDown();
        Grants late = new Grants(Set.of("view"), Map.of());
        for (int i = 0; i < 100 && !late.equals(client.of("a")); i++) {
            Thread.sleep(20);
        }
        assertEquals(late, client.of("a"));
        verify(http, times(1)).makeHmacRequest(any(), any(), any(), any(), any());
    }
}
