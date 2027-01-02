package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.audience.dto.CloseLeadFollowupRequest;
import vacademy.io.admin_core_service.features.audience.dto.CreateLeadFollowupRequest;
import vacademy.io.admin_core_service.features.audience.dto.LeadFollowupDto;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadFollowup;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadFollowupRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.audience.repository.UserLeadProfileRepository;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldValuesRepository;
import vacademy.io.admin_core_service.features.counsellor_workbench.repository.WorkbenchLeadRepository;
import vacademy.io.admin_core_service.features.counsellor_workbench.service.CounsellorScopeService;
import vacademy.io.admin_core_service.features.live_activity.core.LiveActivityCounsellorRecorder;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The follow-up reminder switches (Lead settings → Follow-up fields). Each one off must
 * leave today's behaviour exactly as it is; on, it applies only to its own institute.
 */
class LeadFollowupReplaceTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String RESPONSE = "ar-1";
    private static final String COUNSELLOR = "counsellor-a";

    private LeadFollowupRepository followups;
    private AudienceResponseRepository responses;
    private LeadFollowupSettingService settings;
    private LeadFollowupService service;

    @BeforeEach
    void setUp() {
        followups = mock(LeadFollowupRepository.class);
        responses = mock(AudienceResponseRepository.class);
        settings = mock(LeadFollowupSettingService.class);
        AudienceResponse response = mock(AudienceResponse.class);
        when(response.getUserId()).thenReturn("lead-user-1");
        when(responses.findById(RESPONSE)).thenReturn(Optional.of(response));
        when(followups.save(any(LeadFollowup.class))).thenAnswer(inv -> {
            LeadFollowup f = inv.getArgument(0);
            if (f.getId() == null) f.setId("new-fu");
            return f;
        });

        service = new LeadFollowupService(followups, mock(LiveActivityCounsellorRecorder.class),
                mock(TimelineEventService.class), mock(AuthService.class), responses,
                mock(AudienceRepository.class), mock(CounsellorScopeService.class),
                mock(WorkbenchLeadRepository.class), mock(UserLeadProfileRepository.class),
                mock(LeadStatusRepository.class), mock(CustomFieldValuesRepository.class),
                mock(CustomFieldRepository.class), settings,
                mock(FollowUpInterestTierSync.class),
                mock(vacademy.io.admin_core_service.features.utm_attribution.service.UtmListFilterResolver.class));
    }

    // ── replaceEarlierFollowUps ─────────────────────────────────────────────

    @Test
    void switchOn_loggingAFollowUpClosesTheEnquirysEarlierOpenOnes() {
        when(settings.replaceEarlierFollowUps(INSTITUTE)).thenReturn(true);
        LeadFollowup older = open("old-fu", INSTITUTE);
        when(followups.findByAudienceResponseIdAndIsClosedFalseAndIdNot(RESPONSE, "new-fu"))
                .thenReturn(List.of(older));

        service.create(request(), user(COUNSELLOR), true);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LeadFollowup>> closed = ArgumentCaptor.forClass(List.class);
        verify(followups).saveAll(closed.capture());
        LeadFollowup f = closed.getValue().get(0);
        assertEquals("old-fu", f.getId());
        assertTrue(f.getIsClosed());
        assertEquals("COMPLETED", f.getStatus());
        assertEquals(LeadFollowupService.REPLACED_REASON, f.getCloserReason());
        assertEquals(COUNSELLOR, f.getClosedBy());
    }

    @Test
    void switchOff_loggingAFollowUpLeavesEarlierOnesOpen() {
        when(settings.replaceEarlierFollowUps(INSTITUTE)).thenReturn(false);

        service.create(request(), user(COUNSELLOR), true);

        verify(followups, never()).findByAudienceResponseIdAndIsClosedFalseAndIdNot(anyString(), anyString());
        verify(followups, never()).saveAll(anyList());
    }

    @Test
    void engineFollowUpsLeaveEarlierOnesOpenEvenWithTheSwitchOn() {
        when(settings.replaceEarlierFollowUps(INSTITUTE)).thenReturn(true);

        service.create(request(), user(COUNSELLOR));

        verify(followups, never()).findByAudienceResponseIdAndIsClosedFalseAndIdNot(anyString(), anyString());
        verify(followups, never()).saveAll(anyList());
    }

    @Test
    void markDoneOnAReplacedFollowUpTakesTheCounsellorsNote() {
        LeadFollowup replaced = open("old-fu", INSTITUTE);
        replaced.setIsClosed(true);
        replaced.setStatus("COMPLETED");
        replaced.setCloserReason(LeadFollowupService.REPLACED_REASON);
        when(followups.findById("old-fu")).thenReturn(Optional.of(replaced));

        service.close("old-fu", closeWith("Spoke to the parent, sending fees"), user(COUNSELLOR));

        assertEquals("Spoke to the parent, sending fees", replaced.getCloserReason());
        assertEquals(COUNSELLOR, replaced.getClosedBy());
    }

    @Test
    void closingAFollowUpClosedByHandIsStillRefused() {
        LeadFollowup done = open("done-fu", INSTITUTE);
        done.setIsClosed(true);
        done.setStatus("COMPLETED");
        done.setCloserReason("Called, not interested");
        when(followups.findById("done-fu")).thenReturn(Optional.of(done));

        assertThrows(VacademyException.class,
                () -> service.close("done-fu", closeWith("again"), user(COUNSELLOR)));
    }

    // ── reminder popup: remindAssignedCounsellor / hideRemindersForClosedPeople ──

    @Test
    void noInstituteGiven_remindersAreTheCallersOwnAsBefore() {
        LeadFollowup own = open("own-fu", INSTITUTE);
        when(followups.findByCreatedByAndIsClosedFalseOrderByScheduleTimeAsc(COUNSELLOR)).thenReturn(List.of(own));

        List<LeadFollowupDto> out = service.myPending(user(COUNSELLOR), null, null);

        assertEquals(List.of("own-fu"), ids(out));
        verify(followups, never()).findOpenForReminderInInstitute(anyString(), anyString());
        verify(responses, never()).findLeadIdsClosedByPerson(anyCollection());
        verify(settings, never()).remindAssignedCounsellor(anyString());
    }

    @Test
    void switchesOff_remindersAreTheCallersOwnAsBefore() {
        LeadFollowup own = open("own-fu", INSTITUTE);
        when(followups.findByCreatedByAndIsClosedFalseOrderByScheduleTimeAsc(COUNSELLOR)).thenReturn(List.of(own));

        List<LeadFollowupDto> out = service.myPending(user(COUNSELLOR), null, null, INSTITUTE);

        assertEquals(List.of("own-fu"), ids(out));
        verify(followups, never()).findOpenForReminderInInstitute(anyString(), anyString());
        verify(responses, never()).findLeadIdsClosedByPerson(anyCollection());
    }

    @Test
    void assignedSwitchOn_thisInstitutesRemindersFollowTheLeadOthersStayAsBefore() {
        when(settings.remindAssignedCounsellor(INSTITUTE)).thenReturn(true);
        LeadFollowup ownHere = open("own-here", INSTITUTE, "ar-here", 3);      // lead since moved away
        LeadFollowup ownElsewhere = open("own-elsewhere", OTHER_INSTITUTE, "ar-else", 2);
        LeadFollowup inherited = open("inherited", INSTITUTE, "ar-mine", 1);   // lead now assigned to caller
        when(followups.findByCreatedByAndIsClosedFalseOrderByScheduleTimeAsc(COUNSELLOR))
                .thenReturn(List.of(ownElsewhere, ownHere));
        when(followups.findOpenForReminderInInstitute(COUNSELLOR, INSTITUTE)).thenReturn(List.of(inherited));

        List<LeadFollowupDto> out = service.myPending(user(COUNSELLOR), null, null, INSTITUTE);

        // Sorted by schedule time, earliest first, like the query it replaces.
        assertEquals(List.of("own-elsewhere", "inherited"), ids(out));
    }

    @Test
    void closedPeopleSwitchOn_dropsLeadsWhosePersonIsLostOrConverted() {
        when(settings.hideRemindersForClosedPeople(INSTITUTE)).thenReturn(true);
        LeadFollowup admitted = open("admitted", INSTITUTE, "ar-admitted", 1);
        LeadFollowup live = open("live", INSTITUTE, "ar-live", 2);
        when(followups.findByCreatedByAndIsClosedFalseOrderByScheduleTimeAsc(COUNSELLOR))
                .thenReturn(List.of(admitted, live));
        when(responses.findClosedLeadIds(anyCollection())).thenReturn(List.of());
        when(responses.findLeadIdsClosedByPerson(anyCollection())).thenReturn(List.of("ar-admitted"));

        List<LeadFollowupDto> out = service.myPending(user(COUNSELLOR), null, null, INSTITUTE);

        assertEquals(List.of("live"), ids(out));
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private static List<String> ids(List<LeadFollowupDto> dtos) {
        return dtos.stream().map(LeadFollowupDto::getId).toList();
    }

    private static LeadFollowup open(String id, String institute) {
        return open(id, institute, RESPONSE, 1);
    }

    private static LeadFollowup open(String id, String institute, String responseId, int daysAgo) {
        return LeadFollowup.builder()
                .id(id)
                .audienceResponseId(responseId)
                .instituteId(institute)
                .createdBy("counsellor-old")
                .scheduleTime(new Timestamp(System.currentTimeMillis() - daysAgo * 86_400_000L))
                .build();
    }

    private static CreateLeadFollowupRequest request() {
        CreateLeadFollowupRequest r = new CreateLeadFollowupRequest();
        r.setAudienceResponseId(RESPONSE);
        r.setInstituteId(INSTITUTE);
        r.setScheduleTime(new Timestamp(System.currentTimeMillis() + 86_400_000L));
        r.setContent("Call back tomorrow");
        return r;
    }

    private static CloseLeadFollowupRequest closeWith(String reason) {
        CloseLeadFollowupRequest r = new CloseLeadFollowupRequest();
        r.setCloserReason(reason);
        return r;
    }

    private static CustomUserDetails user(String id) {
        CustomUserDetails u = mock(CustomUserDetails.class);
        when(u.getUserId()).thenReturn(id);
        return u;
    }
}
