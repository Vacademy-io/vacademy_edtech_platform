package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.admin_core_service.features.audience.dto.ProcessedFormDataDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.UserLeadProfile;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.audience.service.LeadAssignmentNotifier;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.counselor_pool.service.CounselorAssignmentService;
import vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.common.auth.dto.UserDTO;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A counsellor the pool picks is told which lead it is, and the lead's history shows it. */
class PoolAssignmentAnnouncedTest {

    private AudienceService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new AudienceService();
        for (Field f : AudienceService.class.getDeclaredFields()) {
            if (f.isAnnotationPresent(Autowired.class) && !f.getType().isPrimitive()) {
                f.setAccessible(true);
                f.set(service, mock(f.getType()));
            }
        }
        Audience audience = new Audience();
        audience.setId("aud-1");
        audience.setInstituteId("inst-1");
        audience.setStatus("ACTIVE");
        audience.setCampaignName("Diploma 2027");
        when(get("audienceRepository", AudienceRepository.class).findById("aud-1")).thenReturn(Optional.of(audience));
        UserDTO user = new UserDTO();
        user.setId("user-1");
        user.setEmail("asha@example.com");
        user.setFullName("Asha Rao");
        when(get("authService", AuthService.class).createUserFromAuthService(any(), eq("inst-1"), anyBoolean()))
                .thenReturn(user);
        when(get("authService", AuthService.class).getUsersFromAuthServiceByUserIds(List.of("user-1")))
                .thenReturn(List.of(user));
        when(get("audienceResponseRepository", AudienceResponseRepository.class).save(any(AudienceResponse.class)))
                .thenAnswer(inv -> {
                    AudienceResponse r = inv.getArgument(0);
                    r.setId("resp-1");
                    return r;
                });
        UserLeadProfile profile = new UserLeadProfile();
        profile.setId("profile-1");
        when(get("userLeadProfileService", UserLeadProfileService.class)
                .assignCounselor(eq("user-1"), eq("inst-1"), eq("c1"), any())).thenReturn(profile);
    }

    private <T> T get(String field, Class<T> type) throws Exception {
        Field f = AudienceService.class.getDeclaredField(field);
        f.setAccessible(true);
        return type.cast(f.get(service));
    }

    private void verifyJourney(String trigger) throws Exception {
        // No actor: a named one would stop the first-response clock on arrival.
        verify(get("timelineEventService", TimelineEventService.class)).logJourneyEvent(
                eq("USER_LEAD_PROFILE"), eq("profile-1"), eq(LeadJourneyActionType.COUNSELOR_ASSIGNED),
                eq("SYSTEM"), isNull(), isNull(), anyString(), anyString(),
                argThat(m -> "c1".equals(((Map<?, ?>) m).get("counselor_id"))
                        && trigger.equals(((Map<?, ?>) m).get("trigger"))),
                eq("user-1"));
    }

    @Test
    void onIntakeTheBellNamesTheLeadAndTheHistoryHasARow() throws Exception {
        when(get("counselorAssignmentService", CounselorAssignmentService.class).assignCounselorOnIntake("aud-1"))
                .thenReturn(Optional.of("c1"));
        service.submitLeadFromFormWebhook("aud-1", ProcessedFormDataDTO.builder()
                .email("asha@example.com").fullName("Asha Rao").phone("+919876543210")
                .formFields(Map.of()).metadata(Map.of()).build(), "META_LEAD_ADS");
        verify(get("leadAssignmentNotifier", LeadAssignmentNotifier.class))
                .notifyAssigned("inst-1", "c1", "Asha Rao", "Diploma 2027", "user-1");
        verifyJourney("POOL");
    }

    @Test
    void afterAnAiCallToo() throws Exception {
        UserLeadProfile profile = new UserLeadProfile();
        profile.setId("profile-1");
        service.announceAiAssignment(profile, "user-1", "inst-1", "aud-1", "c1");
        verify(get("leadAssignmentNotifier", LeadAssignmentNotifier.class))
                .notifyAssigned("inst-1", "c1", "Asha Rao", "Diploma 2027", "user-1");
        verifyJourney("POOL_AFTER_AI_CALL");
    }
}
