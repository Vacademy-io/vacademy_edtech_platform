package vacademy.io.admin_core_service.features.call_intelligence.controller;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.call_intelligence.core.CallIntelligenceEnqueueService;
import vacademy.io.admin_core_service.features.call_intelligence.core.CallIntelligenceQueryService;
import vacademy.io.admin_core_service.features.telephony.core.CallCentreScope;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 2026-12-03: the call intelligence routes only checked the token, so anyone
 *  signed in with a call id could read another institute's transcript. */
class CallIntelligenceControllerAccessTest {

    private final CallIntelligenceQueryService query = mock(CallIntelligenceQueryService.class);
    private final CallIntelligenceEnqueueService enqueue = mock(CallIntelligenceEnqueueService.class);
    private final InstituteAccessValidator access = mock(InstituteAccessValidator.class);
    private final CallCentreScope centres = mock(CallCentreScope.class);
    private final CallIntelligenceController c = new CallIntelligenceController(query, enqueue, access, centres);
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @Test
    void aTranscriptNeedsStaffOfTheCallsInstitute() {
        when(query.instituteOfCall("call-1")).thenReturn(Optional.of("inst-A"));
        doThrow(new ForbiddenException("no")).when(access).requireInstituteStaffOrSuperAdmin(user, "inst-A");
        assertThrows(ForbiddenException.class, () -> c.getTranscript("call-1", user));
        assertThrows(ForbiddenException.class, () -> c.getByCall("call-1", user));
        assertThrows(ForbiddenException.class, () -> c.analyze("call-1", user));
        verify(query, never()).getTranscript(anyString());
        verify(query, never()).getByCallLogId(anyString());
        verify(enqueue, never()).triggerManual(anyString());
    }

    @Test
    void aCallOfAnotherCentreIsRefused() {
        when(user.getUserId()).thenReturn("me");
        when(query.instituteOfCall("call-1")).thenReturn(Optional.of("inst-A"));
        doThrow(new ForbiddenException("no")).when(centres).requireCall("inst-A", "me", "call-1");
        assertThrows(ForbiddenException.class, () -> c.getTranscript("call-1", user));
        verify(query, never()).getTranscript(anyString());
    }

    @Test
    void anUnknownCallIs404() {
        when(query.instituteOfCall("nope")).thenReturn(Optional.empty());
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> c.getTranscript("nope", user));
        assertEquals(404, e.getStatusCode().value());
    }

    @Test
    void staffOfTheInstituteGetTheTranscript() {
        when(query.instituteOfCall("call-1")).thenReturn(Optional.of("inst-A"));
        when(query.getTranscript("call-1")).thenReturn(Optional.empty());
        assertEquals(404, c.getTranscript("call-1", user).getStatusCode().value());
        verify(access).requireInstituteStaffOrSuperAdmin(user, "inst-A");
    }

    @Test
    void aLeadsCallsAreLimitedToTheCallersInstitute() {
        when(query.getByResponseId("lead-1", "inst-A")).thenReturn(List.of());
        c.getByLead("lead-1", "inst-A", user);
        verify(access).requireInstituteStaffOrSuperAdmin(user, "inst-A");
        verify(query).getByResponseId("lead-1", "inst-A");
    }

    @Test
    void anotherCounsellorsAnalyticsNeedThemInTheCallersView() {
        when(user.getUserId()).thenReturn("me");
        when(query.mayViewCounsellor("inst-A", "me", "other")).thenReturn(false);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> c.counsellorCoaching("other", null, null, "inst-A", user));
        assertEquals(403, e.getStatusCode().value());
        assertThrows(ResponseStatusException.class,
                () -> c.counsellorAnalytics("other", null, null, "inst-A", user));
        verify(query, never()).coachingInsights(anyString(), any(), any());

        when(query.mayViewCounsellor("inst-A", "me", "me")).thenReturn(true);
        c.counsellorCoaching(null, null, null, "inst-A", user);           // defaults to self
        verify(query).coachingInsights("me", null, null);
    }

    @Test
    void teamViewsNeedStaffOfTheNamedInstitute() {
        doThrow(new ForbiddenException("no")).when(access).requireInstituteStaffOrSuperAdmin(user, "inst-B");
        assertThrows(ForbiddenException.class, () -> c.teamAnalytics("inst-B", null, null, user));
        assertThrows(ForbiddenException.class, () -> c.teamCoaching("inst-B", null, null, user));
        verify(query, never()).teamAnalytics(anyString(), any(), any(), any());
    }
}
