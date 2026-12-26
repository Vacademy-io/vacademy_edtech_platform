package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.leadagent.service.LeadAgentFieldProvisioner;
import vacademy.io.admin_core_service.features.engagement.providers.LeadResearchDataPointProvider;
import vacademy.io.admin_core_service.features.engagement.service.EngagementReadDao;
import vacademy.io.admin_core_service.features.timeline.entity.TimelineEvent;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Stage 1b of the engagement plan, admin_core side: P12 (lead score from what the lead did, kept current)
 *  and the Lead Agent audience and switch fields (J1, A3). */
class LeadScoreStage1bTest {

    @Test
    @DisplayName("P12: one thing the lead did is already a strong signal; nothing is zero")
    void leadActionCurve() {
        assertEquals(0, LeadScoringService.leadActionScore(0));
        assertEquals(50, LeadScoringService.leadActionScore(1));
        assertEquals(70, LeadScoringService.leadActionScore(2));
        assertEquals(85, LeadScoringService.leadActionScore(3));
        assertEquals(100, LeadScoringService.leadActionScore(9));
    }

    @Test
    @DisplayName("P12: only actions of the lead count, never our own sends, notes or score lines")
    void leadActionsOnly() {
        assertTrue(LeadEngagementSignals.LEAD_ACTIONS.containsAll(List.of("RE_ENQUIRY", "REATTEMPT", "PAYMENT_RECEIVED")));
        // CALLBACK_REQUESTED is also written by the system when a callback did not connect
        for (String ours : List.of("CALLBACK_REQUESTED", "REACHOUT", "NOTE", "STATUS_CHANGED", "SCORE_UPDATED", "COUNSELOR_ASSIGNED",
                "LEAD_SUBMITTED", "LEAD_AGENT_RESEARCH", "FOLLOWUP")) {
            assertFalse(LeadEngagementSignals.LEAD_ACTIONS.contains(ours), ours);
        }
    }

    @Test
    @DisplayName("P12: an AI call is matched on the number however it was stored")
    void phoneForms() {
        assertEquals(List.of("9876543210", "919876543210", "+919876543210", "09876543210"),
                LeadEngagementSignals.phoneForms("+91 98765-43210").subList(0, 4));
        assertTrue(LeadEngagementSignals.phoneForms("12345").isEmpty());
        assertTrue(LeadEngagementSignals.phoneForms(null).isEmpty());
    }

    private static TimelineEvent event(String type, String typeId, String action) {
        TimelineEvent e = new TimelineEvent();
        e.setType(type);
        e.setTypeId(typeId);
        e.setActionType(action);
        return e;
    }

    @Test
    @DisplayName("P12: a lead action queues the lead; the next run recalculates it quietly, once")
    void refreshAfterALeadAction() {
        LeadScoreRefreshJob job = new LeadScoreRefreshJob();
        LeadScoringService scoring = mock(LeadScoringService.class);
        ReflectionTestUtils.setField(job, "scoring", scoring);
        job.onEventSaved(event("AUDIENCE_RESPONSE", "ar1", "RE_ENQUIRY"));
        job.onEventSaved(event("AUDIENCE_RESPONSE", "ar1", "REATTEMPT"));
        job.onEventSaved(event("AUDIENCE_RESPONSE", "ar2", "NOTE"));
        job.onEventSaved(event("AUDIENCE_RESPONSE", "ar3", "SCORE_UPDATED"));
        job.onEventSaved(null);
        assertEquals(1, job.dirtyCount());
        job.refreshDirty();
        verify(scoring).recalculateQuietly("ar1");
        verify(scoring, never()).recalculateQuietly("ar2");
        assertEquals(0, job.dirtyCount());
    }

    @Test
    @DisplayName("P12: one lead that fails does not stop the others")
    void refreshIsBestEffort() {
        LeadScoreRefreshJob job = new LeadScoreRefreshJob();
        LeadScoringService scoring = mock(LeadScoringService.class);
        ReflectionTestUtils.setField(job, "scoring", scoring);
        doThrow(new RuntimeException("gone")).when(scoring).recalculateQuietly("bad");
        job.onEventSaved(event("LEAD", "bad", "RE_ENQUIRY"));
        job.onEventSaved(event("LEAD", "good", "PAYMENT_RECEIVED"));
        job.refreshDirty();
        verify(scoring).recalculateQuietly("good");
    }

    @Test
    @DisplayName("P12: switched off, nothing is recalculated")
    void switchedOff() {
        LeadScoreRefreshJob job = new LeadScoreRefreshJob();
        LeadScoringService scoring = mock(LeadScoringService.class);
        ReflectionTestUtils.setField(job, "scoring", scoring);
        ReflectionTestUtils.setField(job, "enabled", false);
        job.onEventSaved(event("LEAD", "ar1", "RE_ENQUIRY"));
        job.refreshDirty();
        verify(scoring, never()).recalculateQuietly(anyString());
    }

    @Test
    @DisplayName("J1 / A3: the lead list gets Audience and Switch from columns")
    void fields() {
        assertEquals("Audience", LeadAgentFieldProvisioner.FIELDS.get("la_audience"));
        assertEquals("Switch from", LeadAgentFieldProvisioner.FIELDS.get("la_switch_from"));
    }

    @Test
    @DisplayName("J1 / A3: the engine reads the audience, its angle and what they would switch from")
    void researchCarriesTheAudience() throws Exception {
        LeadResearchDataPointProvider provider = new LeadResearchDataPointProvider(mock(EngagementReadDao.class));
        var lead = new ObjectMapper().readTree("""
                {"organisation": {"name": "DPS"},
                 "audience": {"name": "K-12 schools", "angle": "Parent updates and fee reminders in one app"},
                 "switch_from": "Teachmint"}""");
        String block = provider.render(provider.compact(lead));
        assertTrue(block.contains("Audience: K-12 schools"), block);
        assertTrue(block.contains("Angle the institute chose for this audience (follow it): Parent updates"), block);
        assertTrue(block.contains("Uses today (pitch a switch, never run it down): Teachmint"), block);
        String plain = provider.render(provider.compact(new ObjectMapper().readTree("{\"organisation\":{\"name\":\"X\"}}")));
        assertFalse(plain.contains("Audience"), plain);
    }
}
