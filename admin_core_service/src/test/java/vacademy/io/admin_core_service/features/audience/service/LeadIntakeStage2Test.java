package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType;
import vacademy.io.admin_core_service.features.timeline.repository.TimelineEventRepository;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stage 2 of the engagement plan, lead side: source scores (P11) and repeat form fills (R1). */
class LeadIntakeStage2Test {

    @Test
    @DisplayName("P11: vendor ad names score as ads, imports and Lead Agent prospects score low, exact names keep theirs")
    void sourceScores() {
        assertEquals(85, LeadScoringService.calculateSourceScore("META_LEAD_ADS", false));
        assertEquals(85, LeadScoringService.calculateSourceScore("GOOGLE_LEAD_ADS", false));
        assertEquals(90, LeadScoringService.calculateSourceScore("GOOGLE_ADS", false), "an exact name keeps its score");
        assertEquals(85, LeadScoringService.calculateSourceScore("INBOUND_CALL", false));
        assertEquals(75, LeadScoringService.calculateSourceScore("WHATSAPP_FLOW", false));
        assertEquals(70, LeadScoringService.calculateSourceScore("AUDIENCE_CAMPAIGN", false), "a public form");
        assertEquals(40, LeadScoringService.calculateSourceScore("AUDIENCE_CAMPAIGN", true), "a CSV import");
        assertEquals(30, LeadScoringService.calculateSourceScore("LEAD_AGENT", false));
        assertEquals(40, LeadScoringService.calculateSourceScore("MANUAL", true));
        assertEquals(50, LeadScoringService.calculateSourceScore("SOMETHING_NEW", false));
        assertEquals(40, LeadScoringService.calculateSourceScore(null, false));
    }

    @Nested
    @DisplayName("R1: filling the same form again is a re-enquiry on the lead")
    class RepeatSubmission {
        private AudienceService service;
        private AudienceResponseRepository responses;
        private TimelineEventRepository events;
        private TimelineEventService timeline;

        @BeforeEach
        void setUp() {
            service = new AudienceService();
            responses = mock(AudienceResponseRepository.class);
            events = mock(TimelineEventRepository.class);
            timeline = mock(TimelineEventService.class);
            ReflectionTestUtils.setField(service, "audienceResponseRepository", responses);
            ReflectionTestUtils.setField(service, "timelineEventRepository", events);
            ReflectionTestUtils.setField(service, "timelineEventService", timeline);
            AudienceResponse lead = new AudienceResponse();
            lead.setId("ar1");
            lead.setAudienceId("list-1");
            lead.setUserId("u1");
            when(responses.findByAudienceIdAndUserIdAndAudienceStatus(eq("list-1"), eq("u1"), anyString()))
                    .thenReturn(List.of(lead));
        }

        @Test
        @DisplayName("logs RE_ENQUIRY on the existing lead row")
        void logs() {
            service.logRepeatSubmission("list-1", "u1", "WEBSITE", false);
            verify(timeline).logJourneyEvent(eq("AUDIENCE_RESPONSE"), eq("ar1"), eq(LeadJourneyActionType.RE_ENQUIRY),
                    eq("SYSTEM"), any(), anyString(), anyString(), argThat(d -> d.contains("WEBSITE")), any(), eq("u1"));
        }

        @Test
        @DisplayName("a second fill within 10 minutes (a retry, a double click) is not logged again")
        void debounced() {
            when(events.existsByTypeAndTypeIdAndActionTypeAndCreatedAtAfter(eq("AUDIENCE_RESPONSE"), eq("ar1"),
                    eq("RE_ENQUIRY"), any())).thenReturn(true);
            service.logRepeatSubmission("list-1", "u1", "WEBSITE", false);
            verify(timeline, never()).logJourneyEvent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("a row staff submit again (CSV re-upload) or a Lead Agent delivery is not a re-enquiry")
        void notByStaff() {
            service.logRepeatSubmission("list-1", "u1", "AUDIENCE_CAMPAIGN", true);
            service.logRepeatSubmission("list-1", "u1", "LEAD_AGENT", false);
            verify(timeline, never()).logJourneyEvent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("never fails the submission")
        void bestEffort() {
            when(responses.findByAudienceIdAndUserIdAndAudienceStatus(any(), any(), any()))
                    .thenThrow(new RuntimeException("db down"));
            service.logRepeatSubmission("list-1", "u1", "WEBSITE", false);
            verify(timeline, never()).logJourneyEvent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        }
    }
}
