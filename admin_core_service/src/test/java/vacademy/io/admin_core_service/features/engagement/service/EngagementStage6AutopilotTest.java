package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Stage 6a: Autopilot (C1/C2/C3/C5/E7). */
class EngagementStage6AutopilotTest {

    @Test
    @DisplayName("C3: a note or follow-up wakes the engine without holding it; a call or walk-in holds it")
    void notesDoNotHoldAutomation() {
        for (String k : List.of("NOTE", "COMMENT", "FOLLOWUP_SCHEDULED", "FOLLOWUP_CLOSED")) {
            assertFalse(EngagementTimelineWakeHook.KINDS.get(k).human(), k);
        }
        for (String k : List.of("WALK_IN_NOTE", "CALL_LOG", "CALL_MADE")) {
            assertTrue(EngagementTimelineWakeHook.KINDS.get(k).human(), k);
        }
    }

    @Test
    @DisplayName("E7: after answering a reply the engine waits at least two days before its next message")
    void followUpFloorAfterAnswer() {
        assertEquals(48, EngagementReplyResponder.FOLLOW_UP_AFTER_ANSWER_HOURS);
    }

    @Test
    @DisplayName("C5: step down at 5% opt-outs plus complaints, only once there are enough sends to judge")
    void pushbackThreshold() {
        var ok = new EngagementAutoDemotionJob.Day("e", 100, 2, 2);
        var bad = new EngagementAutoDemotionJob.Day("e", 100, 3, 2);
        var few = new EngagementAutoDemotionJob.Day("e", 10, 5, 5);
        assertFalse(EngagementAutoDemotionJob.tooMuchPushback(ok, 20, 5));
        assertTrue(EngagementAutoDemotionJob.tooMuchPushback(bad, 20, 5));
        assertFalse(EngagementAutoDemotionJob.tooMuchPushback(few, 20, 5), "too few sends to judge");
    }

    @Test
    @DisplayName("C5: only an engine that sends on its own is stepped down, and its owners are told once")
    void demoteOnlyAutoEngines() {
        EngagementEngineRepository repo = mock(EngagementEngineRepository.class);
        EngagementPointsOfContact poc = mock(EngagementPointsOfContact.class);
        EngagementAutoDemotionJob job = new EngagementAutoDemotionJob(repo, poc);

        EngagementEngine supervised = new EngagementEngine();
        supervised.setId("sup");
        supervised.setName("Supervised");
        supervised.setInstituteId("i1");
        supervised.setChannels("{\"WHATSAPP\":{\"enabled\":true,\"auto\":false}}");
        when(repo.findById("sup")).thenReturn(Optional.of(supervised));
        job.demote(new EngagementAutoDemotionJob.Day("sup", 100, 10, 0));
        verify(repo, never()).save(any());
        verifyNoInteractions(poc);

        EngagementEngine auto = new EngagementEngine();
        auto.setId("auto");
        auto.setName("Autopilot");
        auto.setInstituteId("i1");
        auto.setChannels("{\"EMAIL\":{\"enabled\":true,\"auto\":true}}");
        when(repo.findById("auto")).thenReturn(Optional.of(auto));
        job.demote(new EngagementAutoDemotionJob.Day("auto", 100, 4, 3));
        assertTrue(Boolean.TRUE.equals(auto.getAutoSendKilled()));
        verify(repo).save(auto);
        verify(poc).alert(eq("i1"), isNull(), contains("Autopilot paused"), contains("7%"),
                eq("ENGINE_AUTOPILOT_PAUSED"), eq("auto"));
    }

    @Test
    @DisplayName("C5: a disabled channel with auto on does not count as sending on its own")
    void sendsOnItsOwn() {
        assertFalse(EngagementAutoDemotionJob.sendsOnItsOwn(null));
        assertFalse(EngagementAutoDemotionJob.sendsOnItsOwn("not json"));
        assertFalse(EngagementAutoDemotionJob.sendsOnItsOwn("{\"EMAIL\":{\"enabled\":false,\"auto\":true}}"));
        assertTrue(EngagementAutoDemotionJob.sendsOnItsOwn("{\"EMAIL\":{\"enabled\":true,\"auto\":true}}"));
    }
}
