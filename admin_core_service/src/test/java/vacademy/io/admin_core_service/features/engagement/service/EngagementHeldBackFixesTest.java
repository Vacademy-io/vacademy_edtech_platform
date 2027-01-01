package vacademy.io.admin_core_service.features.engagement.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.report.EngagementHeldBack;
import vacademy.io.admin_core_service.features.engagement.report.EngagementHeldBackDao;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementActionRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Held back fixes: the backstop cap counts only what reached the person, covered leads, and Held since. */
class EngagementHeldBackFixesTest {

    private static String queryOf(Class<?> repo, String method) {
        for (var m : repo.getMethods()) {
            if (m.getName().equals(method)) {
                return m.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
            }
        }
        throw new AssertionError(method);
    }

    @Test
    @DisplayName("The backstop counts messages and calls that reached the person, not staff tasks or drafts")
    void capCountsOnlyWhatReachedThem() {
        String q = queryOf(EngagementActionRepository.class, "countRecentActionsForSubject");
        assertTrue(q.contains("a.kind = 'TASK' AND a.action_type IN ('SCHEDULE_AI_CALL', 'CALL', 'SEND_MESSAGE', 'SHARE_LINK')"), q);
        assertFalse(q.contains("a.kind IN ('TASK', 'SEND', 'REPLY')"), q);
        assertFalse(q.contains("a.status = 'OPEN'"), q);
        assertTrue(q.contains("NOT (a.kind = 'REPLY' AND a.status = 'DONE' AND a.dispatched_at IS NULL)"), q);
        assertTrue(q.contains("NOT LIKE 'Not delivered:%'"), q);
        assertFalse(q.contains(";"), q);
    }

    private static PolicyGate gate(EngagementActionRepository actions) {
        PolicyGate g = new PolicyGate(mock(EngagementReadDao.class), actions);
        ReflectionTestUtils.setField(g, "actionsPerWindow", 3);
        ReflectionTestUtils.setField(g, "capWindowDays", 7);
        return g;
    }

    private static EngagementMember member() {
        EngagementMember m = new EngagementMember();
        m.setId("m1");
        m.setInstituteId("i1");
        m.setUserId("u1");
        m.setAudienceResponseId("r1");
        return m;
    }

    @Test
    @DisplayName("The engine's own weekly limit is the floor: 4 reached contacts do not stop an engine set to 5")
    void engineLimitIsTheFloor() {
        EngagementActionRepository actions = mock(EngagementActionRepository.class);
        when(actions.countRecentActionsForSubject(anyString(), anyString(), anyString(), any())).thenReturn(4L);
        PolicyGate g = gate(actions);
        assertEquals(PolicyGate.Verdict.PROCEED, g.preDecision(member(), Set.of(), 5));
        assertEquals(PolicyGate.Verdict.SKIP_CAPPED, g.preDecision(member(), Set.of(), 4));
        // The server safety value still applies when an engine sets a lower limit.
        when(actions.countRecentActionsForSubject(anyString(), anyString(), anyString(), any())).thenReturn(2L);
        assertEquals(PolicyGate.Verdict.PROCEED, g.preDecision(member(), Set.of(), 1));
        when(actions.countRecentActionsForSubject(anyString(), anyString(), anyString(), any())).thenReturn(3L);
        assertEquals(PolicyGate.Verdict.SKIP_CAPPED, g.preDecision(member(), Set.of(), 1));
    }

    @Test
    @DisplayName("An engine that counts only its own messages skips the cross-engine backstop; opt-out still wins")
    void engineOnlySkipsBackstop() {
        EngagementActionRepository actions = mock(EngagementActionRepository.class);
        PolicyGate g = gate(actions);
        assertEquals(PolicyGate.Verdict.PROCEED, g.preDecision(member(), Set.of(), 0));
        verify(actions, never()).countRecentActionsForSubject(any(), any(), any(), any());
        assertEquals(PolicyGate.Verdict.SKIP_OPTED_OUT, g.preDecision(member(), Set.of("u1"), 0));
    }

    @Test
    @DisplayName("The floor comes from the engine settings: its weekly limit, the default, or none for engine-only")
    void backstopFloorFromSettings() {
        assertEquals(4, EngagementContactLimit.backstopFloor(null, 4));
        assertEquals(6, EngagementContactLimit.backstopFloor("{\"touchesPerWeek\": 6}", 4));
        assertEquals(0, EngagementContactLimit.backstopFloor("{\"touchesPerWeek\": 6, \"touchCount\": \"ENGINE\"}", 4));
        assertEquals(4, EngagementContactLimit.backstopFloor("not json", 4));
    }

    @Test
    @DisplayName("Held since: a repeated hold for the same reason keeps when it began")
    void holdKeepsItsStart() {
        String q = queryOf(EngagementMemberRepository.class, "setHold");
        assertTrue(q.contains("memory_json -> '_hold' ->> 'reason' = cast(:hold as jsonb) ->> 'reason'"), q);
        assertTrue(q.contains("jsonb_build_object('at', memory_json -> '_hold' ->> 'at')"), q);
        assertFalse(q.contains(";"), q);
    }

    @Test
    @DisplayName("An unreachable lead another live engine is working shows as covered, with that engine's name")
    void coveredByAnotherEngine() {
        EngagementHeldBackDao dao = new EngagementHeldBackDao();
        EntityManager em = mock(EntityManager.class);
        Query query = mock(Query.class);
        List<String> sqls = new ArrayList<>();
        when(em.createNativeQuery(anyString())).thenAnswer(inv -> {
            sqls.add(inv.getArgument(0));
            return query;
        });
        when(query.setParameter(anyString(), any())).thenReturn(query);
        Timestamp t = Timestamp.from(Instant.parse("2027-01-02T04:00:00Z"));
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{"e1", "Lead Agent outreach - email", "r1", "u1", "A", "+911", null,
                "NO_CHANNEL", "no email", t, "2026-12-20T04:00:00Z", "Vacademy"});
        rows.add(new Object[]{"e1", "Lead Agent outreach - email", "r2", "u2", "B", "+912", null,
                "NO_CHANNEL", "no email", t, "2026-12-20T04:00:00Z", null});
        when(query.getResultList()).thenReturn((List) rows);
        ReflectionTestUtils.setField(dao, "em", em);

        List<EngagementHeldBack.Row> out = dao.held(List.of("e1"), null, Instant.now(), 50);
        assertEquals("COVERED", out.get(0).reason());
        assertTrue(out.get(0).detail().contains("Vacademy"), out.get(0).detail());
        assertEquals("NO_CHANNEL", out.get(1).reason());
        assertEquals("no email", out.get(1).detail());
        String sql = sqls.get(0);
        assertFalse(sql.contains("{COVERED_BY}"), sql);
        assertTrue(sql.contains("o.user_id = m.user_id"), sql);
        assertFalse(sql.contains(";"), sql);

        when(query.getResultList()).thenReturn((List) List.<Object[]>of(new Object[]{"COVERED", 3L}));
        Map<String, Long> counts = dao.heldCounts(List.of("e1"), Instant.now());
        assertEquals(3L, counts.get("COVERED"));
        assertFalse(sqls.get(1).contains("{COVERED_BY}"), sqls.get(1));
    }
}
