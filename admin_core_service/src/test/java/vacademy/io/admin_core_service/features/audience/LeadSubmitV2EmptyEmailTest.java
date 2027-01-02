package vacademy.io.admin_core_service.features.audience;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.admin_core_service.features.audience.dto.SubmitLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.audience.service.LeadDeduplicationService;
import vacademy.io.admin_core_service.features.audience.service.PlaceholderEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;

import java.lang.reflect.Field;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Email is optional on website enquiry forms. /lead/submit/v2 used to skip the whole lead
 * creation when the email was empty and answer "Error in submitting the response" (v1 already
 * minted the name+phone placeholder). An empty email must now reach auth-service with the
 * placeholder, exactly like v1; a lead with no email, phone or name still has no identity.
 */
class LeadSubmitV2EmptyEmailTest {

    private static final String PLACEHOLDER = "ashar919000000001@placeholder.test";

    private AudienceService service;
    private AuthService authService;

    @BeforeEach
    void setUp() throws Exception {
        service = new AudienceService();
        for (Field f : AudienceService.class.getDeclaredFields()) {
            if (f.isAnnotationPresent(Autowired.class) && !f.getType().isPrimitive()) {
                f.setAccessible(true);
                f.set(service, mock(f.getType()));
            }
        }
        authService = (AuthService) get("authService");

        Audience audience = new Audience();
        audience.setId("aud-1");
        audience.setInstituteId("inst-1");
        audience.setStatus("ACTIVE");
        audience.setCampaignName("Website");
        when(((AudienceRepository) get("audienceRepository")).findById("aud-1")).thenReturn(Optional.of(audience));

        when(((PlaceholderEmailService) get("placeholderEmailService")).synthesize(any(), any(), any()))
                .thenReturn(PLACEHOLDER);
        when(((LeadDeduplicationService) get("leadDeduplicationService")).checkDuplicate(any(), any(), any(), any()))
                .thenReturn(Optional.empty());
    }

    private Object get(String field) throws Exception {
        Field f = AudienceService.class.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(service);
    }

    private void submitV2(String email, String phone, String name) {
        UserDTO user = new UserDTO();
        user.setEmail(email);
        user.setMobileNumber(phone);
        user.setFullName(name);
        try {
            service.submitLeadV2(SubmitLeadRequestDTO.builder().audienceId("aud-1").sourceType("AUDIENCE_CAMPAIGN")
                    .userDTO(user).build());
        } catch (RuntimeException afterTheUserStep) {
            // what happens after the user is created is not this test's subject
        }
    }

    @Test
    void emptyEmailReachesAuthServiceWithThePlaceholder() {
        submitV2("", "+919000000001", "Asha Rao");

        ArgumentCaptor<UserDTO> sent = ArgumentCaptor.forClass(UserDTO.class);
        verify(authService).createUserFromAuthService(sent.capture(), eq("inst-1"), anyBoolean());
        assertEquals(PLACEHOLDER, sent.getValue().getEmail());
    }

    @Test
    void aGivenEmailIsNeverReplaced() throws Exception {
        submitV2("asha@example.com", "+919000000001", "Asha Rao");

        ArgumentCaptor<UserDTO> sent = ArgumentCaptor.forClass(UserDTO.class);
        verify(authService).createUserFromAuthService(sent.capture(), eq("inst-1"), anyBoolean());
        assertEquals("asha@example.com", sent.getValue().getEmail());
        verify((PlaceholderEmailService) get("placeholderEmailService"), never()).synthesize(any(), any(), any());
    }

    @Test
    void noEmailPhoneOrNameStillCreatesNothing() {
        submitV2("", "", "");

        verify(authService, never()).createUserFromAuthService(any(), any(), anyBoolean());
    }
}
