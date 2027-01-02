package vacademy.io.admin_core_service.features.engagement.report;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Stage 7: Action Center (M, N1, N2.8), health alerts (L, H5) and the morning email (H3, M7). */
class EngagementStage7ActionCenterTest {

    @Test
    @DisplayName("M2: a call ends in one bucket, technical faults first, then no conversation, then by length")
    void callBuckets() {
        assertEquals("TECHNICAL", EngagementActionCenterService.bucketOf(8, 2, "RED", null, null));
        assertEquals("NO_CONVERSATION", EngagementActionCenterService.bucketOf(30, 0, "GREEN", null, null));
        assertEquals("NO_CONVERSATION", EngagementActionCenterService.bucketOf(30, 4, "GREEN", "Voicemail", null));
        assertEquals("WRONG_PERSON", EngagementActionCenterService.bucketOf(30, 6, null, "Wrong_Number", null));
        assertEquals("OUTCOME", EngagementActionCenterService.bucketOf(90, 40, null, "Demo_Interested", null));
        assertEquals("GREETING_HANGUP", EngagementActionCenterService.bucketOf(6, 2, null, null, null));
        assertEquals("PITCH_HANGUP", EngagementActionCenterService.bucketOf(25, 5, null, null, null));
        assertEquals("GOOD_NO_OUTCOME", EngagementActionCenterService.bucketOf(120, 60, null, "Not_Interested", null));
        // An older call with no word count is not a silent call: it is judged on length.
        assertEquals("PITCH_HANGUP", EngagementActionCenterService.bucketOf(30, null, null, null, null));
        assertEquals("GOOD_NO_OUTCOME", EngagementActionCenterService.bucketOf(120, null, null, null, null));
    }

    @Test
    @DisplayName("M2: shares add up, and only calls with a recording are offered to listen to, three at most")
    void callCauses() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            rows.add(new Object[] {25, 5, null, null, null, null, "pitch " + i, "https://rec/" + i, "Lead " + i,
                    Timestamp.from(Instant.now()), null});
        }
        rows.add(new Object[] {8, 2, "RED", null, null, null, null, null, "Silent", Timestamp.from(Instant.now()), null});
        var causes = EngagementActionCenterService.callCauses(rows);
        assertEquals("TECHNICAL", causes.get(0).bucket());
        assertEquals(0, causes.get(0).samples().size(), "no recording, nothing to play");
        var pitch = causes.stream().filter(c -> c.bucket().equals("PITCH_HANGUP")).findFirst().orElseThrow();
        assertEquals(5, pitch.count());
        assertEquals(83.3, pitch.share());
        assertEquals(3, pitch.samples().size());
    }

    @Test
    @DisplayName("N1: each card carries the period before, its split, and what needs a person")
    void headline() {
        Map<String, Long> cur = new LinkedHashMap<>();
        cur.put("interested", 10L);
        cur.put("interestedNotContacted", 3L);
        cur.put("interested.AI_CALL", 6L);
        cur.put("positive.WHATSAPP", 4L);
        cur.put("positive.EMAIL", 1L);
        cur.put("positiveAnsweredByAi", 2L);
        cur.put("positiveHandled", 1L);
        cur.put("positiveWaiting", 2L);
        cur.put("result.POSITIVE", 2L);
        Map<String, Long> prev = Map.of("interested", 5L, "positive.WHATSAPP", 2L, "result.NEEDS_TIME", 1L);
        var cards = EngagementActionCenterService.headline(cur, prev, 4);
        var byKey = new LinkedHashMap<String, EngagementActionCenter.Card>();
        cards.forEach(c -> byKey.put(c.key(), c));
        assertEquals(10, byKey.get("interested").value());
        assertEquals(5, byKey.get("interested").previous());
        assertEquals(3, byKey.get("interested").warn());
        assertEquals(6L, byKey.get("interested").parts().get("AI_CALL"));
        assertEquals(11, byKey.get("positiveReplies").value(), "WhatsApp 4 + email 1 + AI-call interest 6");
        assertEquals(4, byKey.get("whatsappPositive").value());
        assertEquals(3, byKey.get("answered").value());
        assertEquals(2, byKey.get("answered").warn());
        assertEquals(2, byKey.get("demoResults").value());
        assertEquals(1, byKey.get("demoResults").previous());
        assertEquals(4, byKey.get("demoResults").warn(), "results not entered");
    }

    @Test
    @DisplayName("H2: a holding reply for pricing asks for a price sheet; call advice needs enough calls")
    void advice() {
        Map<String, long[]> asks = new LinkedHashMap<>();
        asks.put("wants_pricing", new long[] {23, 9});
        asks.put("wants_details", new long[] {4, 0});
        var few = List.of(new EngagementActionCenter.CallCause("PITCH_HANGUP", 8, 80.0, List.of()),
                new EngagementActionCenter.CallCause("OUTCOME", 2, 20.0, List.of()));
        var advice = EngagementActionCenterService.advice(asks, 0, 0, few);
        assertEquals(1, advice.size());
        assertEquals("UPLOAD_PRICE_SHEET", advice.get(0).key());
        assertEquals(23, advice.get(0).count());
        assertEquals(9, advice.get(0).affected());

        var many = List.of(new EngagementActionCenter.CallCause("PITCH_HANGUP", 40, 40.0, List.of()),
                new EngagementActionCenter.CallCause("OUTCOME", 60, 60.0, List.of()));
        var callAdvice = EngagementActionCenterService.advice(Map.of(), 2, 1, many);
        assertTrue(callAdvice.stream().anyMatch(a -> a.key().equals("CALLS_PITCH_HANGUP")));
        assertTrue(callAdvice.stream().anyMatch(a -> a.key().equals("ANSWER_REPLIES")));
        assertTrue(callAdvice.stream().anyMatch(a -> a.key().equals("CONTACT_INTERESTED")));
    }

    @Test
    @DisplayName("L: a problem alerts once, in the 15 minutes it crosses its limit")
    void crossedOnce() {
        Instant now = Instant.parse("2026-12-28T10:00:00Z");
        Duration six = Duration.ofHours(6);
        assertTrue(EngagementHealthAlertJob.crossed(now.minus(six), six, now));
        assertTrue(EngagementHealthAlertJob.crossed(now.minus(six).minus(Duration.ofMinutes(14)), six, now));
        assertFalse(EngagementHealthAlertJob.crossed(now.minus(six).minus(Duration.ofMinutes(15)), six, now),
                "already alerted in the run before");
        assertFalse(EngagementHealthAlertJob.crossed(now.minus(six).plusSeconds(60), six, now), "not yet");
        assertFalse(EngagementHealthAlertJob.crossed(null, six, now));
    }

    @Test
    @DisplayName("L: the page lists stalled, late, paused and failing engines, and stuck calls")
    void health() {
        EngagementActionCenterDao dao = mock(EngagementActionCenterDao.class);
        InstituteTimezoneService tz = mock(InstituteTimezoneService.class);
        EngagementActionCenterService service = new EngagementActionCenterService(dao, tz);
        Instant now = Instant.now();
        Timestamp old = Timestamp.from(now.minus(Duration.ofHours(8)));
        when(dao.enginePulse(eq("i1"), any())).thenReturn(List.of(
                new Object[] {"e1", "Stalled", "ACTIVE", false, 12L, old, null, 0L, 0L, 0L},
                new Object[] {"e2", "Paused", "ACTIVE", true, 0L, Timestamp.from(now), old, 5L, 0L, 0L},
                new Object[] {"e3", "Late", "ACTIVE", false, 0L, Timestamp.from(now), old, 4L, 100L, 30L},
                new Object[] {"e4", "Fine", "ACTIVE", false, 3L, Timestamp.from(now), null, 0L, 100L, 5L}));
        when(dao.stuckCalls(eq("i1"), any())).thenReturn(new Object[] {old, 7L, "insufficient balance"});
        var health = service.health("i1", now);
        assertTrue(health.stream().anyMatch(h -> h.stage().equals("DECIDING") && h.engineId().equals("e1") && h.count() == 12));
        assertTrue(health.stream().anyMatch(h -> h.stage().equals("AUTOPILOT_PAUSED") && h.engineId().equals("e2")));
        assertFalse(health.stream().anyMatch(h -> h.stage().equals("SENDING") && h.engineId().equals("e2")),
                "a paused engine's late sends are the pause, not a second problem");
        assertTrue(health.stream().anyMatch(h -> h.stage().equals("SENDING") && h.engineId().equals("e3")));
        assertTrue(health.stream().anyMatch(h -> h.stage().equals("WHATSAPP_FAILING") && h.engineId().equals("e3")));
        assertTrue(health.stream().noneMatch(h -> "e4".equals(h.engineId())));
        assertTrue(health.stream().anyMatch(h -> h.stage().equals("AI_CALLS") && h.reason().equals("insufficient balance")));
    }

    @Test
    @DisplayName("H3: a quiet day sends nothing; a busy one lists what needs a person, with lead text escaped")
    void dailyEmail() {
        var quietPipeline = new EngagementActionCenter.Pipeline(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        var quiet = new EngagementActionCenter(1, Instant.now(), Instant.now(), "Asia/Kolkata",
                List.of(new EngagementActionCenter.Card("replies", 0, 0, Map.of(), 0)), List.of(), quietPipeline,
                List.of(), List.of(), List.of(), List.of());
        assertNull(EngagementDailyEmail.build(null, quiet, "https://x/engagement-engines/dashboard"));

        var task = new EngagementActionCenter.Task("UNANSWERED_REPLY", "r1", "u1", "<b>Asha</b>", "Nikita",
                "WHATSAPP", null, Instant.now(), "a1", "e1");
        var busy = new EngagementActionCenter(1, Instant.now(), Instant.now(), "Asia/Kolkata",
                List.of(new EngagementActionCenter.Card("replies", 4, 2, Map.of("WHATSAPP", 4L), 0)), List.of(task),
                new EngagementActionCenter.Pipeline(2, 1, 0, 0, 1, 0, 0, 0, 0, 1, 0), List.of(), List.of(),
                List.of(new EngagementActionCenter.Advice("UPLOAD_PRICE_SHEET", 23, 9)), List.of());
        var mail = EngagementDailyEmail.build(null, busy, "https://x/engagement-engines/dashboard");
        assertNotNull(mail);
        assertEquals("Engagement today: 1 thing needs you", mail.title());
        assertTrue(mail.html().contains("&lt;b&gt;Asha&lt;/b&gt;"));
        assertTrue(mail.html().contains("Reply not answered"));
        assertTrue(mail.html().contains("+100% vs the day before"));
        assertTrue(mail.html().contains("Upload one"));
        assertTrue(mail.html().contains("Result not entered: 1"));
    }
}
