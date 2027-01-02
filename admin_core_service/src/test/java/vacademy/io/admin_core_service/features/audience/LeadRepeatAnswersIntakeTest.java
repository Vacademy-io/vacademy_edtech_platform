package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.admin_core_service.features.audience.dto.SubmitLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.CounsellorMode;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.DedupAction;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.ReattemptSettings;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.RepeatLeadSettings;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.StatusMode;
import vacademy.io.admin_core_service.features.audience.service.LeadDeduplicationService;
import vacademy.io.admin_core_service.features.audience.service.PlaceholderEmailService;
import vacademy.io.admin_core_service.features.audience.service.RepeatEnquiryAnswersService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.common.auth.dto.UserDTO;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A website form filled again: the lead already in the list gets the new answers, only with the switch on. */
class LeadRepeatAnswersIntakeTest {

    private static final String ALREADY = "You have already submitted your response for this campaign";

    private AudienceService service;
    private RepeatEnquiryAnswersService answers;
    private AudienceResponse lead;

    @BeforeEach
    void setUp() throws Exception {
        service = new AudienceService();
        for (Field f : AudienceService.class.getDeclaredFields()) {
            if (f.isAnnotationPresent(Autowired.class) && !f.getType().isPrimitive()) {
                f.setAccessible(true);
                f.set(service, mock(f.getType()));
            }
        }
        answers = get("repeatEnquiryAnswersService");
        Audience audience = new Audience();
        audience.setId("aud-1");
        audience.setInstituteId("inst-1");
        audience.setStatus("ACTIVE");
        audience.setCampaignName("Website");
        when(this.<AudienceRepository>get("audienceRepository").findById("aud-1")).thenReturn(Optional.of(audience));
        when(this.<PlaceholderEmailService>get("placeholderEmailService").synthesize(any(), any(), any())).thenReturn("asha@placeholder.test");

        UserDTO person = new UserDTO();
        person.setId("user-1");
        person.setEmail("asha@placeholder.test");
        when(this.<AuthService>get("authService").createUserFromAuthService(any(), any(), anyBoolean())).thenReturn(person);
        lead = AudienceResponse.builder().id("lead-1").audienceId("aud-1").userId("user-1").build();
        AudienceResponseRepository responses = get("audienceResponseRepository");
        when(responses.existsByAudienceIdAndUserId("aud-1", "user-1")).thenReturn(true);
        when(responses.findByAudienceIdAndUserIdAndAudienceStatus("aud-1", "user-1", "ACTIVE")).thenReturn(List.of(lead));
        when(this.<CustomFieldRepository>get("customFieldRepository").findAllById(any()))
                .thenReturn(List.of(CustomFields.builder().id("program").build()));
    }

    @SuppressWarnings("unchecked")
    private <T> T get(String field) throws Exception {
        Field f = AudienceService.class.getDeclaredField(field);
        f.setAccessible(true);
        return (T) f.get(service);
    }

    private void updateAnswers(boolean on) throws Exception {
        ReattemptSettings reattempt = new ReattemptSettings(false, true, false, false, false, null, true, false, false, on);
        when(this.<LeadDeduplicationService>get("leadDeduplicationService").checkDuplicate(any(), any(), any(), any()))
                .thenReturn(Optional.of(new LeadDeduplicationService.DuplicateMatch(DedupAction.ALLOW_REASSIGN, null,
                        new RepeatLeadSettings(CounsellorMode.SAME_AS_PREVIOUS, null, null, StatusMode.KEEP_EXISTING, true, false, reattempt))));
    }

    private String submit(Function<SubmitLeadRequestDTO, String> form, String staffId) {
        UserDTO user = new UserDTO();
        user.setEmail("");
        user.setMobileNumber("+919000000001");
        user.setFullName("Asha");
        return form.apply(SubmitLeadRequestDTO.builder().audienceId("aud-1").sourceType("AUDIENCE_CAMPAIGN").userDTO(user)
                .createdByUserId(staffId).customFieldValues(Map.of("program", "Not sure", "unknown", "x")).build());
    }

    @Test
    void bothFormRoutesPutTheNewAnswersOnTheLead() throws Exception {
        updateAnswers(true);
        for (Function<SubmitLeadRequestDTO, String> form : List.<Function<SubmitLeadRequestDTO, String>>of(service::submitLead, service::submitLeadV2)) {
            org.mockito.Mockito.clearInvocations(answers);
            assertEquals(ALREADY, submit(form, null));
            verify(answers).apply(lead, Map.of("program", "Not sure"), "AUDIENCE_CAMPAIGN");
        }
    }

    @Test
    void nothingChangesWithTheSwitchOffWithoutARuleOrForRowsStaffAdd() throws Exception {
        assertEquals(ALREADY, submit(service::submitLeadV2, null));
        updateAnswers(false);
        assertEquals(ALREADY, submit(service::submitLeadV2, null));
        updateAnswers(true);
        assertEquals(ALREADY, submit(service::submitLead, "staff-1"));
        verify(answers, never()).apply(any(), any(), any());
    }

    @Test
    void aFailureNeverLosesTheEnquiry() throws Exception {
        updateAnswers(true);
        doThrow(new RuntimeException("db")).when(answers).apply(any(), any(), any());
        assertEquals(ALREADY, submit(service::submitLeadV2, null));
    }
}
