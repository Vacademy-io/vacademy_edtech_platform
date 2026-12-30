package vacademy.io.admin_core_service.features.engagement.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The Held back view: held leads, waiting and skipped engine calls, per reason, live engines only. */
class EngagementHeldBackServiceTest {

    private EngagementHeldBackDao dao;
    private EngagementHeldBackService service;

    private static EngagementEngine engine(String id, String status) {
        EngagementEngine e = new EngagementEngine();
        e.setId(id);
        e.setStatus(status);
        return e;
    }

    private static EngagementHeldBack.Row row(String kind, String reason) {
        return new EngagementHeldBack.Row(kind, reason, "why", "e1", "Voom sales", "r1", "u1", "Asha", "+919000000001",
                Instant.now().plusSeconds(3600), Instant.now());
    }

    @BeforeEach
    void setUp() {
        dao = mock(EngagementHeldBackDao.class);
        EngagementEngineRepository engines = mock(EngagementEngineRepository.class);
        when(engines.findByInstituteIdOrderByCreatedAtDesc("i1")).thenReturn(List.of(
                engine("e1", "ACTIVE"), engine("e2", "PAUSED"), engine("e3", "ARCHIVED"), engine("e4", "DRAFT")));
        service = new EngagementHeldBackService(engines, dao);
        when(dao.heldCounts(any(), any())).thenReturn(Map.of("CONTACT_LIMIT", 3L));
        when(dao.held(any(), any(), any(), anyInt())).thenReturn(List.of(row("HELD", "CONTACT_LIMIT")));
        when(dao.calls(eq("i1"), any(), eq(true), any(), any(), anyInt())).thenReturn(List.of(row("CALL_WAITING", "CALL_WAITING")));
        when(dao.calls(eq("i1"), any(), eq(false), any(), any(), anyInt())).thenReturn(List.of());
    }

    @Test
    void everythingHeldWithCountsPerReason() {
        EngagementHeldBack v = service.build("i1", null, null);
        assertEquals(3L, v.counts().get("CONTACT_LIMIT"));
        assertEquals(1L, v.counts().get("CALL_WAITING"));
        assertEquals(0L, v.counts().get("CALL_SKIPPED"));
        assertEquals(2, v.rows().size());
        verify(dao).heldCounts(eq(List.of("e1", "e2")), any());
    }

    @Test
    void oneReasonShowsOnlyItsRows() {
        EngagementHeldBack v = service.build("i1", null, "CALL_WAITING");
        assertEquals(1, v.rows().size());
        assertEquals("CALL_WAITING", v.rows().get(0).kind());
        verify(dao, never()).held(any(), any(), any(), anyInt());
        service.build("i1", null, "CONTACT_LIMIT");
        verify(dao).held(any(), eq("CONTACT_LIMIT"), any(), anyInt());
    }

    @Test
    void oneEngine() {
        service.build("i1", "e2", null);
        verify(dao).held(eq(List.of("e2")), isNull(), any(), anyInt());
        EngagementHeldBack v = service.build("i1", null, null);
        assertFalse(v.rows().isEmpty());
        verify(dao, org.mockito.Mockito.atLeastOnce()).calls(eq("i1"), any(), anyBoolean(), any(), any(), anyInt());
    }
}
