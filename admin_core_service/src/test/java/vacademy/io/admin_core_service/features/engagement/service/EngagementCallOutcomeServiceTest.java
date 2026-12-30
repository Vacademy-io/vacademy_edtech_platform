package vacademy.io.admin_core_service.features.engagement.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementEngineRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementMemberRepository;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries;
import vacademy.io.admin_core_service.features.engagement.repository.EngagementReplyMemberQueries.LiveMember;
import vacademy.io.admin_core_service.features.engagement.service.EngagementCallOutcomeService.Verdict;
import vacademy.io.admin_core_service.features.telephony.core.AiCallFollowThrough;
import vacademy.io.admin_core_service.features.telephony.persistence.entity.AiCallResult;
import vacademy.io.admin_core_service.features.telephony.persistence.repository.AiCallResultRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A hot AI call reaches the team now; a refusal leaves the engine. Both only for an engine's own agent. */
class EngagementCallOutcomeServiceTest {

    private EngagementReplyMemberQueries queries;
    private EngagementLeadOutcomeService outcomes;
    private EngagementTeamAlertService alerts;
    private AiCallResultRepository results;
    private AiCallFollowThrough followThrough;
    private EngagementMemberRepository members;
    private EngagementCallOutcomeService service;
    private final EngagementEngine engine = new EngagementEngine();
    private final EngagementMember member = new EngagementMember();
    private final LiveMember live = mock(LiveMember.class);

    @BeforeEach
    void setUp() {
        queries = mock(EngagementReplyMemberQueries.class);
        outcomes = mock(EngagementLeadOutcomeService.class);
        alerts = mock(EngagementTeamAlertService.class);
        results = mock(AiCallResultRepository.class);
        followThrough = mock(AiCallFollowThrough.class);
        EngagementEngineRepository engines = mock(EngagementEngineRepository.class);
        members = mock(EngagementMemberRepository.class);
        service = new EngagementCallOutcomeService(queries, engines, members, outcomes, alerts, results);
        ReflectionTestUtils.setField(service, "followThrough", followThrough);
        engine.setId("e1");
        engine.setName("Engine One");
        member.setId("m1");
        when(live.getEngineId()).thenReturn("e1");
        when(live.getMemberId()).thenReturn("m1");
        when(engines.findById("e1")).thenReturn(Optional.of(engine));
        when(members.findById("m1")).thenReturn(Optional.of(member));
        when(queries.findLiveMembersOfLeadForAgent("i1", "r1", "u1", "agent1")).thenReturn(List.of(live));
        when(followThrough.createHotLeadFollowup(any(), any(), any(), any(), any(), any())).thenReturn("fu1");
    }

    private static AiCallResult call(String disposition, String followUp) {
        AiCallResult r = new AiCallResult();
        r.setId("res1");
        r.setCampaignId("agent1");
        r.setDisposition(disposition);
        r.setFollowUp(followUp);
        r.setPhoneNumber("+919000000001");
        r.setCustomerName("Asha");
        r.setAiSummary("Runs civil classes and asked for a demo.");
        Map<String, Object> qa = new LinkedHashMap<>();
        qa.put("Did they agree to a demo?", "Yes, today after 4 PM.");
        qa.put("Email address, if given", null);
        qa.put("Did they ask not to be called again?", false);
        r.setExtractedQa(qa);
        return r;
    }

    @Test
    @DisplayName("labels: any agent's wording for a booking, interest or refusal; a negative is never hot")
    void readsLabels() {
        assertEquals(Verdict.BOOKED, EngagementCallOutcomeService.verdict("Demo_Booked"));
        assertEquals(Verdict.BOOKED, EngagementCallOutcomeService.verdict("Counselling_Scheduled"));
        assertEquals(Verdict.BOOKED, EngagementCallOutcomeService.verdict("meeting fixed"));
        assertEquals(Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Interested"));
        assertEquals(Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Likely_Interested"));
        assertEquals(Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdict("Not_Interested"));
        assertEquals(Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdict("Wrong_Number"));
        assertEquals(Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdict("Not_Relevant"));
        assertEquals(Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdict("Do_Not_Call"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict("Demo_Cancelled"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict("Meeting_Declined"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict("Incomplete_Call"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict("Callback"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict(null));
    }

    @Test
    @DisplayName("G7: a booked demo with the agreed time: the engine sends the one alert, a follow-up due now, SKIP corrected to CALL")
    void bookedDemoHasOneAlert() {
        AiCallResult r = call("Demo_Booked", "SKIP");
        r.setRawPayload("{\"meetingRequested\":true,\"meetingDatetimeIso\":\"2026-12-31T16:00:00+05:30\"}");
        service.onCallEnded(r, "r1", "u1", "i1");

        verify(alerts).notifyCallOutcome(eq(engine), eq(member), eq("res1"), eq("Demo agreed: Asha"), any());
        verify(followThrough).createHotLeadFollowup(any(), eq("r1"), eq("u1"), eq("i1"), any(), contains("Confirm it"));
        verify(results).updateFollowUp(eq("res1"), eq("CALL"), startsWith("Confirm the demo"));
        verify(members).prioritise(eq(List.of("m1")), any());
        verifyNoInteractions(outcomes);
    }

    @Test
    @DisplayName("G7: a booked label with no agreed time is interest: the team is told to call, not that a demo was agreed")
    void bookedDemoReachesTheTeam() {
        service.onCallEnded(call("Demo_Booked", "SKIP"), "r1", "u1", "i1");

        var detail = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(alerts).notifyCallOutcome(eq(engine), eq(member), eq("res1"), eq("Interested: Asha"), detail.capture());
        assertTrue(detail.getValue().contains("Yes, today after 4 PM."), detail.getValue());
        assertTrue(detail.getValue().contains("Runs civil classes"), detail.getValue());
        assertTrue(detail.getValue().contains("follow-up"), detail.getValue());
        assertFalse(detail.getValue().contains("Email address"), detail.getValue());
        assertFalse(detail.getValue().contains("not to be called"), detail.getValue());
        verify(followThrough).createHotLeadFollowup(any(), eq("r1"), eq("u1"), eq("i1"), any(), contains("Call them"));
        verify(members).prioritise(eq(List.of("m1")), any());
        verifyNoInteractions(outcomes);
    }

    @Test
    @DisplayName("interested: the team is told; a CALL verdict stays as the analyser wrote it")
    void interestedReachesTheTeam() {
        service.onCallEnded(call("Interested", "CALL"), "r1", "u1", "i1");

        verify(alerts).notifyCallOutcome(eq(engine), eq(member), eq("res1"), eq("Interested: Asha"), any());
        verify(followThrough).createHotLeadFollowup(any(), any(), any(), any(), any(), contains("Call them"));
        verify(results, never()).updateFollowUp(any(), any(), any());
        verify(members).prioritise(eq(List.of("m1")), any());
    }

    @Test
    @DisplayName("interested still reaches the team when putting them first fails")
    void prioritiseFailureIsBestEffort() {
        when(members.prioritise(any(), any())).thenThrow(new RuntimeException("db"));

        service.onCallEnded(call("Interested", "CALL"), "r1", "u1", "i1");

        verify(alerts).notifyCallOutcome(eq(engine), eq(member), eq("res1"), eq("Interested: Asha"), any());
    }

    @Test
    @DisplayName("a refusal or wrong number leaves the engine and alerts nobody")
    void refusalLeaves() {
        service.onCallEnded(call("Not_Interested", "SKIP"), "r1", "u1", "i1");
        service.onCallEnded(call("Wrong_Number", "SKIP"), "r1", "u1", "i1");

        verify(outcomes).exitAfterCall(eq("i1"), eq(List.of(live)), eq("Not_Interested"), any());
        verify(outcomes).exitAfterCall(eq("i1"), eq(List.of(live)), eq("Wrong_Number"), any());
        verifyNoInteractions(alerts);
        verify(members, never()).prioritise(any(), any());
    }

    @Test
    @DisplayName("a lead not in this agent's engine (a bulk campaign) sends no email and changes nothing")
    void outsideAnEngineDoesNothing() {
        when(queries.findLiveMembersOfLeadForAgent(any(), any(), any(), any())).thenReturn(List.of());

        service.onCallEnded(call("Demo_Booked", "SKIP"), "r1", "u1", "i1");

        verifyNoInteractions(alerts, outcomes, followThrough, results);
    }

    @Test
    @DisplayName("an ordinary outcome does not even look the lead up")
    void ordinaryOutcomeIsCheap() {
        service.onCallEnded(call("Incomplete", "SKIP"), "r1", "u1", "i1");

        verifyNoInteractions(queries, alerts, outcomes, followThrough, results);
    }

    @Test
    @DisplayName("a missing id binds as an empty string, not an untyped null")
    void missingIdsBindEmpty() {
        service.onCallEnded(call("Interested", "CALL"), null, "u1", "i1");

        verify(queries).findLiveMembersOfLeadForAgent("i1", "", "u1", "agent1");
    }

    @Test
    @DisplayName("P3: a wrong number on a Lead Agent lead with another phone moves to it and stays in the engine")
    void aWrongNumberMovesToTheNextPhone() {
        EngagementContactRotation rotation = mock(EngagementContactRotation.class);
        when(rotation.rotateAfterWrongNumber("i1", "r1")).thenReturn(Optional.of("+919811122233"));
        ReflectionTestUtils.setField(service, "contactRotation", rotation);
        service.onCallEnded(call("Wrong_Number", "SKIP"), "r1", "u1", "i1");
        verify(outcomes, org.mockito.Mockito.never()).exitAfterCall(any(), any(), any(), any());
        verify(members).prioritise(eq(List.of("m1")), any());
    }

    @Test
    @DisplayName("P3: with no other phone a wrong number still ends the lead's place in the engine")
    void aWrongNumberWithNothingElseExits() {
        EngagementContactRotation rotation = mock(EngagementContactRotation.class);
        when(rotation.rotateAfterWrongNumber("i1", "r1")).thenReturn(Optional.empty());
        ReflectionTestUtils.setField(service, "contactRotation", rotation);
        service.onCallEnded(call("Wrong_Number", "SKIP"), "r1", "u1", "i1");
        verify(outcomes).exitAfterCall(eq("i1"), any(), eq("Wrong_Number"), any());
        // A plain "not interested" never looks for another number.
        service.onCallEnded(call("Not_Interested", "SKIP"), "r1", "u1", "i1");
        verify(rotation, org.mockito.Mockito.times(1)).rotateAfterWrongNumber(any(), any());
    }

    @Test
    @DisplayName("S3: labels that mean interest without the word, and the interest the provider recorded")
    void interestBeyondTheWord() {
        assertEquals(Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Hot_Lead"));
        assertEquals(Verdict.INTERESTED, EngagementCallOutcomeService.verdict("Send_Brochure"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict("Fee_Too_High"));
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdict("Pricing_Objection"));
        AiCallResult high = call("Call_Completed", null);
        high.setInterestLevel("High");
        assertEquals(Verdict.INTERESTED, EngagementCallOutcomeService.verdictOf(high));
        AiCallResult low = call("Call_Completed", null);
        low.setInterestLevel("Low");
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdictOf(low));
        AiCallResult notInterestedLevel = call("Call_Completed", null);
        notInterestedLevel.setInterestLevel("Not interested");
        assertEquals(Verdict.NONE, EngagementCallOutcomeService.verdictOf(notInterestedLevel));
        AiCallResult refused = call("Not_Interested", null);
        refused.setInterestLevel("High");
        assertEquals(Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdictOf(refused));
    }

    @Test
    @DisplayName("S2: interest on another agent's call still reaches the lead's engine")
    void interestOnAnotherAgent() {
        when(queries.findLiveMembersOfLeadForAgent(any(), any(), any(), any())).thenReturn(List.of());
        when(queries.findLiveMembersOfLead("i1", "r1", "u1")).thenReturn(List.of(live));

        service.onCallEnded(call("Interested", null), "r1", "u1", "i1");

        verify(alerts).notifyCallOutcome(eq(engine), eq(member), eq("res1"), eq("Interested: Asha"), any());
    }

    @Test
    @DisplayName("S2: no engine holds the lead any more: it still goes to the interested-leads counsellor")
    void interestWithNoMember() {
        EngagementInterestHandover handover = mock(EngagementInterestHandover.class);
        ReflectionTestUtils.setField(service, "interestHandover", handover);
        when(queries.findLiveMembersOfLeadForAgent(any(), any(), any(), any())).thenReturn(List.of());

        service.onCallEnded(call("Interested", null), "r1", "u1", "i1");

        verify(handover).handOverLead(eq("i1"), eq("r1"), eq("AI_CALL"), contains("interest"), any());
        verifyNoInteractions(alerts, outcomes);
    }

    @Test
    @DisplayName("a refusal on another agent's call does not touch this lead's engines")
    void refusalStaysWithItsAgent() {
        when(queries.findLiveMembersOfLeadForAgent(any(), any(), any(), any())).thenReturn(List.of());

        service.onCallEnded(call("Not_Interested", null), "r1", "u1", "i1");

        verify(queries, never()).findLiveMembersOfLead(any(), any(), any());
        verifyNoInteractions(outcomes);
    }

    /** Call 99b61c6e (2026-12-30, Voom Sales agent): the caller agreed to a demo, the report said Incomplete. */
    private static AiCallResult refusedBooking(int callerWords, Integer rating) {
        AiCallResult r = call("Incomplete", "SKIP");
        r.setCallerWordCount(callerWords);
        r.setLeadRating(rating);
        r.setRawPayload("{\"disposition\":\"Incomplete\",\"dispositionDowngradedFrom\":\"Demo_Booked\","
                + "\"meetingRequested\":false,\"meetingDatetimeIso\":null,\"meetingDatetimeText\":\"tomorrow, 2 p.m.\"}");
        return r;
    }

    @Test
    @DisplayName("G5: a booking the voice bot refused, from a caller who talked, is interest for a counsellor")
    void refusedBookingIsInterest() {
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED,
                EngagementCallOutcomeService.verdictOf(refusedBooking(41, 8)));
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED,
                EngagementCallOutcomeService.verdictOf(refusedBooking(41, null)));
    }

    @Test
    @DisplayName("G5: a hot rating counts only when the caller really talked, and never over a refusal")
    void ratingNeedsAConversation() {
        AiCallResult hello = call("Incomplete", null);
        hello.setCallerWordCount(4);
        hello.setLeadRating(9);
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdictOf(hello));
        AiCallResult talked = call("Incomplete", null);
        talked.setCallerWordCount(30);
        talked.setLeadRating(8);
        assertEquals(EngagementCallOutcomeService.Verdict.INTERESTED, EngagementCallOutcomeService.verdictOf(talked));
        talked.setLeadRating(5);
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdictOf(talked));
        AiCallResult refused = call("Not_Interested", null);
        refused.setCallerWordCount(40);
        refused.setLeadRating(9);
        assertEquals(EngagementCallOutcomeService.Verdict.TURNED_DOWN, EngagementCallOutcomeService.verdictOf(refused));
    }

    @Test
    @DisplayName("G5: an interest label the voice bot refused (the caller showed none) stays no decision")
    void refusedInterestIsNotInterest() {
        AiCallResult r = call("Incomplete", null);
        r.setCallerWordCount(20);
        r.setLeadRating(3);
        r.setRawPayload("{\"dispositionDowngradedFrom\":\"Interested\"}");
        assertEquals(EngagementCallOutcomeService.Verdict.NONE, EngagementCallOutcomeService.verdictOf(r));
    }

    @Test
    @DisplayName("G5: the refused booking reaches the engine's counsellor hand-over")
    void refusedBookingIsHandedOver() {
        EngagementInterestHandover handover = mock(EngagementInterestHandover.class);
        ReflectionTestUtils.setField(service, "interestHandover", handover);
        service.onCallEnded(refusedBooking(41, 8), "r1", "u1", "i1");
        verify(handover).handOver(eq(engine), eq("m1"), eq("AI_CALL"), contains("interest"), any(), eq(false));
    }
}
