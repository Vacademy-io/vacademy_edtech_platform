package vacademy.io.common.logging;

import io.sentry.SentryEvent;
import io.sentry.protocol.Message;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SentryEventBudgetTest {

    private final AtomicLong now = new AtomicLong(1_000_000_000_000L);
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
    };
    private final SentryEventBudget budget = new SentryEventBudget(clock);

    private static SentryEvent logEvent(String template) {
        SentryEvent e = new SentryEvent();
        Message m = new Message();
        m.setMessage(template);
        e.setMessage(m);
        return e;
    }

    @Test
    void oneKindIsCappedPerHour_othersStillGetThrough() {
        int sent = 0;
        for (int i = 0; i < 50; i++) {
            if (budget.process(logEvent("Payment failed for order " + i), null) != null) sent++;
        }
        assertEquals(SentryEventBudget.PER_KIND_PER_HOUR, sent);
        assertNotNull(budget.process(logEvent("A different failure"), null));
    }

    @Test
    void theCapResetsNextHour() {
        for (int i = 0; i < 30; i++) budget.process(logEvent("same"), null);
        assertNull(budget.process(logEvent("same"), null));
        now.addAndGet(60L * 60 * 1000);
        assertNotNull(budget.process(logEvent("same"), null));
    }

    @Test
    void totalPerHourIsCapped() {
        int sent = 0;
        for (int i = 0; i < 300; i++) {
            if (budget.allow("kind-" + (char) ('a' + i % 26) + (i / 26 % 26 > 0 ? "x" + (char) ('a' + i / 26) : ""))) sent++;
        }
        assertEquals(SentryEventBudget.TOTAL_PER_HOUR, sent);
    }

    @Test
    void idsEmailsAndNumbersDoNotMakeANewKind() {
        assertEquals(
                SentryEventBudget.normalize("Session not found (ID: 8bc7ff9d-a4df-457d-9798-e752914b7354) for a@b.com after 12ms"),
                SentryEventBudget.normalize("Session not found (ID: 11111111-2222-3333-4444-555555555555) for x.y@z.in after 7ms"));
        assertFalse(SentryEventBudget.normalize("abc 123").contains("123"));
        assertTrue(SentryEventBudget.normalize("x".repeat(500)).length() <= 160);
    }

    @Test
    void exceptionKindUsesTypeAndMessage() {
        SentryEvent a = new SentryEvent(new IllegalStateException("boom 1"));
        SentryEvent b = new SentryEvent(new IllegalStateException("boom 2"));
        SentryEvent c = new SentryEvent(new IllegalArgumentException("boom 1"));
        assertEquals(SentryEventBudget.kindOf(a), SentryEventBudget.kindOf(b));
        assertFalse(SentryEventBudget.kindOf(a).equals(SentryEventBudget.kindOf(c)));
    }
}
